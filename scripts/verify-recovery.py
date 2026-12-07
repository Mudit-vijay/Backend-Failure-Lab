"""Real SIGKILL/SIGTERM checks with private state. Never kill a process or remove a container not created here."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "worker/target/bfl-worker.jar"
DOCKER = os.environ.get("BFL_DOCKER_BIN", "/usr/bin/docker")


def run(arguments, env=None, expected=0, timeout=90):
    result = subprocess.run(arguments, cwd=ROOT, env=env, capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout)
    if result.returncode != expected:
        raise RuntimeError(f"Unexpected exit {result.returncode}, expected {expected}: {arguments[0]}\n"
                           + result.stdout[-4000:] + result.stderr[-2000:])
    return result.stdout


def value(text, key):
    match = re.search(r"^" + re.escape(key) + r": ([^\n]+)$", text, re.MULTILINE)
    if not match:
        raise RuntimeError("Missing journal field " + key)
    return match.group(1).strip("'\"")


def inventory():
    return set(run([DOCKER, "container", "ls", "-a", "--no-trunc", "--format", "{{.ID}}"], timeout=20).split())


def verify():
    if not sys.platform.startswith("linux"):
        raise RuntimeError("Run recovery verification inside Ubuntu/Linux")
    original_inventory = inventory()
    base = Path(tempfile.mkdtemp(prefix="bfl-crash-check-"))
    report_path = ROOT / "worker/target/recovery-live-report.json"
    report = {"status": "RUNNING", "startedAtEpoch": time.time(), "temporaryRoot": str(base), "checks": []}
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    processes = []
    logs = []

    def environment(name):
        return dict(os.environ, BFL_STATE_ROOT=str(base / name / "state"))

    def spawn(name, arguments):
        folder = base / name
        folder.mkdir(parents=True, exist_ok=True)
        output = (folder / "process.log").open("w", encoding="utf-8")
        logs.append(output)
        process = subprocess.Popen(arguments, cwd=ROOT, env=environment(name), stdout=output, stderr=subprocess.STDOUT)
        processes.append(process)
        return process

    def wait_for(name, process, predicate, timeout=90):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            files = list((base / name / "state/journals").glob("*.yaml"))
            if len(files) == 1:
                text = files[0].read_text(encoding="utf-8")
                if predicate(text):
                    return files[0], text
            if process.poll() is not None:
                raise RuntimeError(name + " exited before checkpoint\n" + (base / name / "process.log").read_text()[-4000:])
            time.sleep(0.05)
        raise RuntimeError(name + " did not reach checkpoint")

    def kill(process):
        process.send_signal(signal.SIGKILL)
        process.wait(timeout=10)

    def recover(name):
        return run(["java", "-jar", str(JAR), "recover"], env=environment(name))

    def validate(name, id, outcome):
        state = base / name / "state"
        journal = (state / "journals" / (id + ".yaml")).read_text(encoding="utf-8")
        if value(journal, "phase") != "COMPLETE" or value(journal, "delivery") != "PENDING":
            raise RuntimeError(name + ": attempt not finalized in pending outbox")
        result = (state / "outbox" / (id + ".yaml")).read_bytes()
        if hashlib.sha256(result).hexdigest() != value(journal, "resultSha256"):
            raise RuntimeError(name + ": report digest mismatch")
        text = result.decode("utf-8")
        if not re.search(r"^  outcome: " + outcome + r"$", text, re.MULTILINE) or "localCleanup: SUCCEEDED\n" not in text:
            raise RuntimeError(name + ": recovered outcome mismatch\n" + text[-4000:])
        if list(state.glob("work-*")) or (state / "QUARANTINED").exists():
            raise RuntimeError(name + ": unresolved local state")
        if inventory() != original_inventory:
            raise RuntimeError(name + ": inventory mismatch; no broad cleanup will be performed")
        print("PASS recovery:", name, outcome, flush=True)
        report["checks"].append({"scenario": name, "outcome": outcome, "attemptId": id, "cleanup": "SUCCEEDED"})
        return journal, result

    try:
        # Deterministic intent-before-checkpoint crash windows, using a test-only main class.
        for name in ["workspace-only", "uncheckpointed-container", "saved-assessment"]:
            process = spawn(name, ["java", "-cp", str(ROOT / "worker/target/test-classes") + ":" + str(JAR),
                                   "io.github.muditvijay.bfl.worker.RecoveryProcessFixture", name])
            path, text = wait_for(name, process, lambda document: (base / name / "process.log").exists()
                                  and "READY " in (base / name / "process.log").read_text())
            id = value(text, "attemptId")
            kill(process)
            recover(name)
            validate(name, id, "TEST_FAILED" if name == "saved-assessment" else "INTERRUPTED")
            recover(name)  # Repeated recovery must not duplicate execution or reports.
            if len(list((base / name / "state/outbox").glob("*.yaml"))) != 1:
                raise RuntimeError("Recovery duplicated an outbox entry")

        # Kill the actual hello CLI during execution, then start a new real assessment.
        name = "hello-auto-recovery"
        source = base / "infinite/Main.java"
        source.parent.mkdir()
        source.write_text("public class Main { public static void main(String[] args) { while(true) {} } }", encoding="utf-8")
        process = spawn(name, ["java", "-jar", str(JAR), "run", "--source", str(source)])
        path, text = wait_for(name, process, lambda document: value(document, "phase") == "RUNNING")
        id = value(text, "attemptId"); kill(process)
        recover(name)
        validate(name, id, "INTERRUPTED")
        # Leave a second interrupted real execution; new run must recover it automatically.
        name = "automatic-startup"
        process = spawn(name, ["java", "-jar", str(JAR), "run", "--source", str(source)])
        path, text = wait_for(name, process, lambda document: value(document, "phase") == "RUNNING")
        id = value(text, "attemptId"); kill(process)
        output = run(["java", "-jar", str(JAR), "run", "--source", str(ROOT / "labs/hello-java/v1/starter/Main.java")],
                     env=environment(name))
        if "Outcome: PASSED\n" not in output:
            raise RuntimeError("Automatic recovery did not permit the new valid run")
        validate(name, id, "INTERRUPTED")
        if len(list((base / name / "state/outbox").glob("*.yaml"))) != 2:
            raise RuntimeError("Automatic startup lost or duplicated a report")

        # Actual project CLI is killed while the probe waits for a deliberately delayed app.
        name = "project-sigkill"
        changes = base / "delayed-changes"
        reference = ROOT / "labs/spring-idempotency/v1/solutions/reference"
        shutil.copytree(reference, changes)
        service = changes / "src/main/java/bfl/lab/OrderService.java"
        service.write_text(service.read_text().replace("this.store = store;", "this.store = store; try { Thread.sleep(30000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }"), encoding="utf-8")
        process = spawn(name, ["java", "-jar", str(JAR), "run-project", "--lab-root", str(ROOT / "labs/spring-idempotency/v1"), "--changes", str(changes)])
        path, text = wait_for(name, process, lambda document: value(document, "phase") == "ASSESSING", timeout=150)
        id = value(text, "attemptId"); kill(process)
        recover(name)
        validate(name, id, "INTERRUPTED")

        name = "hello-sigterm"
        process = spawn(name, ["java", "-jar", str(JAR), "run", "--source", str(source)])
        path, text = wait_for(name, process, lambda document: value(document, "phase") == "RUNNING")
        id = value(text, "attemptId")
        process.send_signal(signal.SIGTERM)
        process.wait(timeout=90)
        validate(name, id, "INTERRUPTED")

        # Outbox survives restart; bad digest cannot acknowledge or mutate it.
        name = "saved-assessment"
        path = next((base / name / "state/journals").glob("*.yaml"))
        text = path.read_text(); id = value(text, "attemptId"); digest = value(text, "resultSha256")
        output = run(["java", "-jar", str(JAR), "outbox"], env=environment(name))
        if id not in output or digest not in output:
            raise RuntimeError("Pending report missing from outbox")
        run(["java", "-jar", str(JAR), "ack", id, "--sha256", "0" * 64], env=environment(name), expected=20)
        run(["java", "-jar", str(JAR), "ack", id, "--sha256", digest], env=environment(name))
        run(["java", "-jar", str(JAR), "ack", id, "--sha256", digest], env=environment(name))
        if id in run(["java", "-jar", str(JAR), "outbox"], env=environment(name)):
            raise RuntimeError("Acknowledged report remains pending")
        if not (base / name / "state/outbox" / (id + ".yaml")).exists():
            raise RuntimeError("Acknowledgement deleted the immutable report")
        report["checks"].append({"scenario": "durable-outbox-ack", "outcome": "ACKNOWLEDGED", "remoteDelivery": False})
        print("PASS recovery: durable-outbox-ack LOCAL_ONLY", flush=True)
        report["status"] = "PASS"
    except Exception as error:
        report["status"] = "FAIL"; report["error"] = str(error)
        print("Preserved recovery evidence at", base, file=sys.stderr)
        raise
    finally:
        for process in processes:
            if process.poll() is None:
                process.kill(); process.wait(timeout=10)
        for output in logs: output.close()
        report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    shutil.rmtree(base)


if __name__ == "__main__":
    try: verify()
    except Exception as error:
        print("RECOVERY CHECK FAILED:", error, file=sys.stderr)
        sys.exit(1)
