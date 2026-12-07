"""Real multi-file Spring Boot acceptance. No remote database, public port or unrelated cleanup."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
LAB = ROOT / "labs/spring-idempotency/v1"
RELATIVE_SERVICE = Path("src/main/java/bfl/lab/OrderService.java")
RELATIVE_STORE = Path("src/main/java/bfl/lab/IdempotencyStore.java")


def inventory(docker):
    result = subprocess.run([docker, "container", "ls", "-a", "--no-trunc", "--format", "{{.ID}}"],
                            capture_output=True, text=True, timeout=20, check=True)
    return set(result.stdout.split())


def verify():
    if not sys.platform.startswith("linux"):
        raise RuntimeError("Run the project verification inside Ubuntu/Linux")
    docker = os.environ.get("BFL_DOCKER_BIN", "/usr/bin/docker")
    before = inventory(docker)
    temporary = Path(tempfile.mkdtemp(prefix="bfl-project-check-"))
    state = temporary / "state"
    environment = dict(os.environ, BFL_STATE_ROOT=str(state))
    results = []
    report_path = ROOT / "worker/target/project-live-report.json"
    report = {"status": "RUNNING", "startedAtEpoch": time.time(), "temporaryRoot": str(temporary), "checks": results}
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

    def fixture(name, directory, outcome, exit_code, changed_files=None, passing_tests=None, extra_env=None, lab_root=LAB):
        result = subprocess.run(["java", "-jar", str(ROOT / "worker/target/bfl-worker.jar"),
                                 "run-project", "--lab-root", str(lab_root), "--changes", str(directory)],
                                cwd=ROOT, env=dict(environment, **(extra_env or {})), capture_output=True,
                                text=True, encoding="utf-8", errors="replace", timeout=240)
        output = result.stdout
        if result.returncode != exit_code:
            raise RuntimeError(f"{name}: expected exit {exit_code}, got {result.returncode}\n" + output[-5000:] + result.stderr[-2000:])
        if outcome not in {"INVALID_INPUT", "INFRA_ERROR"}:
            if f"Outcome: {outcome}\n" not in output or "Cleanup: SUCCEEDED\n" not in output:
                raise RuntimeError(name + ": outcome or cleanup mismatch\n" + output[-5000:])
            if changed_files is not None and f"Changed files: {changed_files}\n" not in output:
                raise RuntimeError(name + ": incorrect replacement count")
        elif outcome + ":" not in result.stderr:
            raise RuntimeError(name + ": missing explicit input/infrastructure error")
        pass_count = sum(line.startswith("PASS ") for line in output.splitlines())
        fail_count = sum(line.startswith("FAIL ") for line in output.splitlines())
        if passing_tests is not None and (pass_count != passing_tests or pass_count + fail_count != 7):
            raise RuntimeError(name + ": incorrect behavioral test results\n" + output[-5000:])
        if state.exists() and (list(state.glob("work-*")) or list(state.glob("project-*")) or (state / "QUARANTINED").exists()):
            raise RuntimeError(name + ": unresolved workspace or quarantine")
        results.append({"fixture": name, "outcome": outcome, "changedFiles": changed_files,
                        "passingTests": pass_count, "failingTests": fail_count, "exitCode": result.returncode})
        print("PASS project:", name, outcome, flush=True)

    try:
        starter = temporary / "starter"
        starter.mkdir()
        fixture("broken-starter", starter, "TEST_FAILED", 10, changed_files=0)
        fixture("two-file-reference", LAB / "solutions/reference", "PASSED", 0, changed_files=2, passing_tests=7)

        # Author a temporary policy allowing a third existing domain file. Its new helper is
        # called by the changed service, proving this is a genuine three-file project build.
        configured = temporary / "three-file-lab"
        shutil.copytree(LAB / "base", configured / "base")
        original_yaml = (LAB / "lab.yaml").read_text(encoding="utf-8")
        anchor = "  - src/main/java/bfl/lab/IdempotencyStore.java\n"
        if original_yaml.count(anchor) != 1:
            raise RuntimeError("Update the three-file fixture to match the published YAML")
        expanded_yaml = original_yaml.replace(anchor, anchor + "  - src/main/java/bfl/lab/StoredRequest.java\n")
        (configured / "lab.yaml").write_text(expanded_yaml, encoding="utf-8")
        three_changes = temporary / "three-file-changes"
        shutil.copytree(LAB / "solutions/reference", three_changes)
        service = (three_changes / RELATIVE_SERVICE).read_text(encoding="utf-8")
        condition = "!previous.item().equals(item) || previous.quantity() != quantity"
        if condition not in service:
            raise RuntimeError("Update the three-file fixture for the reference service")
        (three_changes / RELATIVE_SERVICE).write_text(service.replace(condition, "!previous.matches(item, quantity)"), encoding="utf-8")
        stored_request = three_changes / "src/main/java/bfl/lab/StoredRequest.java"
        stored_request.write_text('''package bfl.lab;
public record StoredRequest(String item, int quantity, Order order) {
    public boolean matches(String candidateItem, int candidateQuantity) {
        return item.equals(candidateItem) && quantity == candidateQuantity;
    }
}
''', encoding="utf-8")
        fixture("yaml-three-file-reference", three_changes, "PASSED", 0, changed_files=3, passing_tests=7, lab_root=configured)

        limited = temporary / "limited-lab"
        shutil.copytree(LAB / "base", limited / "base")
        (limited / "lab.yaml").write_text(original_yaml.replace("maxFileBytes: 65536", "maxFileBytes: 32"), encoding="utf-8")
        fixture("yaml-configured-size-limit", LAB / "solutions/reference", "INVALID_INPUT", 2, lab_root=limited)

        partial = temporary / "partial"
        (partial / RELATIVE_SERVICE).parent.mkdir(parents=True)
        shutil.copyfile(LAB / "solutions/reference" / RELATIVE_SERVICE, partial / RELATIVE_SERVICE)
        fixture("one-file-incomplete-fix", partial, "TEST_FAILED", 10, changed_files=1)

        invalid = temporary / "compile-error"
        (invalid / RELATIVE_SERVICE).parent.mkdir(parents=True)
        (invalid / RELATIVE_SERVICE).write_text("broken Java syntax\n", encoding="utf-8")
        fixture("compiler-error", invalid, "COMPILATION_FAILED", 11, changed_files=1)

        startup = temporary / "startup-error"
        (startup / RELATIVE_SERVICE).parent.mkdir(parents=True)
        source = (LAB / "solutions/reference" / RELATIVE_SERVICE).read_text(encoding="utf-8")
        source = source.replace("this.store = store;", 'this.store = store; if (System.nanoTime() > 0) throw new IllegalStateException("startup fixture");')
        (startup / RELATIVE_SERVICE).write_text(source, encoding="utf-8")
        shutil.copyfile(LAB / "solutions/reference" / RELATIVE_STORE, startup / RELATIVE_STORE)
        fixture("application-startup-error", startup, "STARTUP_FAILED", 15, changed_files=2)

        forbidden = temporary / "forbidden"
        forbidden.mkdir()
        (forbidden / "pom.xml").write_text("forbidden build replacement", encoding="utf-8")
        fixture("protected-pom-rejected", forbidden, "INVALID_INPUT", 2)
        fixture("wrong-sdk-rejected", starter, "INFRA_ERROR", 20,
                extra_env={"BFL_PROJECT_IMAGE": "eclipse-temurin:21-jdk-jammy"})
        if inventory(docker) != before:
            raise RuntimeError("Container inventory changed; inspect resources without pruning")
        report["status"] = "PASS"
    except Exception as error:
        report["status"] = "FAIL"
        report["error"] = str(error)
        print("Preserved diagnostic state at", temporary, file=sys.stderr)
        raise
    finally:
        report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    # Only remove the exact private fixture directory after complete success.
    shutil.rmtree(temporary)
    return results


if __name__ == "__main__":
    try:
        verify()
    except Exception as error:
        print("PROJECT CHECK FAILED:", error, file=sys.stderr)
        sys.exit(1)
