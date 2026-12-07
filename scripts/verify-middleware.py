"""Real PostgreSQL/HTTP admission verification, called by the maintained check.py gate."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def run(args, env=None, expected=0, timeout=30):
    result = subprocess.run(args, cwd=ROOT, env=env, capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout)
    if result.returncode != expected:
        raise RuntimeError(f"Command failed: {args[0]} (exit {result.returncode})\n" + result.stdout[-8000:] + result.stderr[-3000:])
    return result.stdout


def verify(offline=False):
    if not sys.platform.startswith("linux"):
        raise RuntimeError("Use the maintained gate inside Ubuntu/Linux")
    docker = os.environ.get("BFL_DOCKER_BIN", "/usr/bin/docker")
    report_path = ROOT / "middleware/target/postgres-live-report.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    started = time.time()
    report = {"status": "RUNNING", "startedAtEpoch": started, "database": "ephemeral PostgreSQL 17", "remoteDatabaseUsed": False}
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    attempt = str(uuid.uuid4())
    name = "bfl-middleware-check-" + attempt
    container = None
    original = set(run([docker, "ps", "-aq", "--no-trunc"]).split())
    environment = dict(os.environ, POSTGRES_PASSWORD=secrets.token_urlsafe(32))
    try:
        run([docker, "image", "inspect", "postgres:17-alpine"])
        # Persist generated intent locally before create; it also identifies a lost create acknowledgement.
        report.update(containerName=name, fixtureId=attempt)
        report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
        container = run([docker, "create", "--pull", "never", "--name", name,
                         "--label", "bfl.test=middleware-admission", "--label", "bfl.fixture=" + attempt,
                         "--cpus", "1", "--memory", "384m", "--memory-swap", "384m", "--pids-limit", "128",
                         "--publish", "127.0.0.1::5432", "--tmpfs", "/var/lib/postgresql/data:rw,nosuid,nodev,size=256m",
                         "--env", "POSTGRES_USER=bfl_test", "--env", "POSTGRES_DB=bfl_it", "--env", "POSTGRES_PASSWORD",
                         "postgres:17-alpine"], env=environment).strip()
        run([docker, "start", container])
        for _ in range(60):
            ready = subprocess.run([docker, "exec", container, "pg_isready", "-U", "bfl_test", "-d", "bfl_it"], capture_output=True, timeout=10)
            if ready.returncode == 0:
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("Isolated PostgreSQL did not become ready")
        details = json.loads(run([docker, "inspect", container]))[0]
        port = details["NetworkSettings"]["Ports"]["5432/tcp"][0]["HostPort"]
        environment.update(BFL_TEST_DB_URL="jdbc:postgresql://127.0.0.1:" + port + "/bfl_it",
                           BFL_TEST_DB_PASSWORD=environment["POSTGRES_PASSWORD"], BFL_TEST_DB_GUARD="ephemeral-container")
        lab = ROOT / "labs/spring-idempotency/v1"
        base_files = {path.relative_to(lab / "base").as_posix(): path.read_bytes()
                      for path in (lab / "base").rglob("*") if path.is_file()}
        def fingerprint(files):
            canonical = "".join(path + "\0" + hashlib.sha256(content).hexdigest() + "\n" for path, content in sorted(files.items()))
            return hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        environment["BFL_TEST_BASE_SHA256"] = fingerprint(base_files)
        environment["BFL_TEST_CONFIGURATION_SHA256"] = hashlib.sha256((lab / "lab.yaml").read_bytes()).hexdigest()
        for path in (lab / "solutions/reference").rglob("*"):
            if path.is_file():
                base_files[path.relative_to(lab / "solutions/reference").as_posix()] = path.read_bytes()
        environment["BFL_TEST_REFERENCE_SHA256"] = fingerprint(base_files)
        args = ["mvn", "-B", "-ntp", "-f", "middleware/pom.xml", "-Ppostgres-it", "clean", "verify"]
        if offline:
            args.insert(1, "-o")
        print(run(args, env=environment, timeout=600), end="", flush=True)
        suites = list((ROOT / "middleware/target/failsafe-reports").glob("TEST-*.xml"))
        totals = {key: 0 for key in ["tests", "failures", "errors", "skipped"]}
        if not suites:
            raise RuntimeError("Missing PostgreSQL integration evidence")
        for path in suites:
            if path.stat().st_mtime < started - 2:
                raise RuntimeError("Stale integration evidence")
            suite = ET.parse(path).getroot()
            for key in totals:
                totals[key] += int(suite.get(key, "0"))
        if totals["tests"] == 0 or any(totals[key] for key in ["failures", "errors", "skipped"]):
            raise RuntimeError("Incomplete PostgreSQL verification: " + str(totals))
        report["integrationTests"] = totals
        report["status"] = "PASS"
    except Exception as error:
        report["status"] = "FAIL"
        report["error"] = str(error)
        raise
    finally:
        try:
            # Inspect only this generated exact name. Never stop/prune other containers.
            found = json.loads(run([docker, "container", "ls", "-a", "--no-trunc", "--filter", "name=^/" + name + "$", "--format", "json"]) or "{}")
            if found:
                actual_id = found["ID"]
                details = json.loads(run([docker, "inspect", actual_id]))[0]
                labels = details["Config"]["Labels"]
                if details["Name"] != "/" + name or labels.get("bfl.test") != "middleware-admission" or labels.get("bfl.fixture") != attempt or (container and actual_id != container):
                    raise RuntimeError("Fixture ownership mismatch; no cleanup performed")
                run([docker, "rm", "-f", actual_id])
            if set(run([docker, "ps", "-aq", "--no-trunc"]).split()) != original:
                raise RuntimeError("Container inventory changed; inspect without broad cleanup")
            report["cleanup"] = "SUCCEEDED"
        except Exception as error:
            report["status"] = "FAIL"; report["cleanup"] = "NOT_CONFIRMED"; report["cleanupError"] = str(error)
            raise
        finally:
            report_path.parent.mkdir(parents=True, exist_ok=True)
            report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("PASS middleware: PostgreSQL transactions, concurrent retries, HTTP ownership and durable replay", flush=True)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--offline", action="store_true")
    try:
        verify(parser.parse_args().offline)
    except Exception as error:
        print("MIDDLEWARE CHECK FAILED:", error, file=sys.stderr)
        sys.exit(1)
