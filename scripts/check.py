"""Maintained development gate. Use Ubuntu/Linux; --live adds isolated Docker checks."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def command(arguments, *, env=None, timeout=300, expected=0):
    result = subprocess.run(arguments, cwd=ROOT, env=env, capture_output=True,
                            text=True, encoding="utf-8", errors="replace", timeout=timeout)
    if result.returncode != expected:
        raise RuntimeError(f"Command failed: {arguments[0]} (exit {result.returncode}, expected {expected})\n"
                           + result.stdout[-6000:] + result.stderr[-6000:])
    return result.stdout


def container_ids(docker):
    output = command([docker, "container", "ls", "-a", "--no-trunc", "--format", "{{.ID}}"])
    return set(output.split())


def live_checks():
    if not sys.platform.startswith("linux"):
        raise RuntimeError("Run live checks inside Ubuntu/Linux")
    docker = os.environ.get("BFL_DOCKER_BIN", "/usr/bin/docker")
    before = container_ids(docker)
    checks = []
    fixtures = [
        ("correct-output", 'System.out.println("Backend Failure Lab: Java execution works!");', "PASSED", 0),
        ("wrong-output", 'System.out.println("wrong");', "TEST_FAILED", 10),
        ("compiler-error", "broken syntax", "COMPILATION_FAILED", 11),
        ("runtime-error", 'throw new IllegalStateException("fixture failure");', "RUNTIME_ERROR", 12),
        ("infinite-loop", "while (true) {}", "TIMED_OUT", 13),
        ("output-flood", 'while (true) System.out.println("bounded-output-check");', "OUTPUT_LIMIT_EXCEEDED", 14),
    ]
    with tempfile.TemporaryDirectory(prefix="bfl-foundation-check-") as temporary:
        base = Path(temporary)
        environment = dict(os.environ, BFL_STATE_ROOT=str(base / "state"))
        for name, body, outcome, exit_code in fixtures:
            source = base / "source" / name / "Main.java"
            source.parent.mkdir(parents=True)
            source.write_text("public class Main { public static void main(String[] args) { "
                              + body + " } }\n", encoding="utf-8")
            output = command(["java", "-jar", str(ROOT / "worker/target/bfl-worker.jar"),
                              "run", "--source", str(source)], env=environment, timeout=90, expected=exit_code)
            if f"Outcome: {outcome}\n" not in output or "Cleanup: SUCCEEDED\n" not in output:
                raise RuntimeError("Unexpected assessment or cleanup for " + name + "\n" + output[-4000:])
            if list((base / "state").glob("attempt-*")):
                raise RuntimeError("Worker left a source workspace after " + name)
            checks.append({"fixture": name, "outcome": outcome, "cleanup": "SUCCEEDED"})
            print("PASS live:", name, outcome, flush=True)
    after = container_ids(docker)
    if before != after:
        raise RuntimeError("Container inventory changed; inspect resources, do not prune unrelated containers")
    return checks


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--live", action="store_true", help="Run real isolated Docker fixtures")
    parser.add_argument("--offline", action="store_true", help="Use cached Maven dependencies only")
    options = parser.parse_args()
    if not sys.platform.startswith("linux"):
        raise RuntimeError("Run the maintained gate inside Ubuntu/Linux")
    report_path = ROOT / "worker/target/check-report.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    # Never leave an old success report looking like this run's result.
    report = {"status": "RUNNING", "startedAtEpoch": time.time(), "liveRequested": options.live}
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    try:
        arguments = ["mvn", "-B", "-ntp", "-f", "worker/pom.xml", "verify"]
        if options.offline:
            arguments.insert(1, "-o")
        print("RUN: Maven build and tests", flush=True)
        print(command(arguments), end="", flush=True)
        suites = list((ROOT / "worker/target/surefire-reports").glob("TEST-*.xml"))
        if not suites:
            raise RuntimeError("No unit test reports were produced")
        totals = {key: 0 for key in ["tests", "failures", "errors", "skipped"]}
        for path in suites:
            if path.stat().st_mtime < report["startedAtEpoch"] - 2:
                raise RuntimeError("Stale unit test report: " + path.name)
            suite = ET.parse(path).getroot()
            for key in totals:
                totals[key] += int(suite.get(key, "0"))
        if totals["tests"] == 0 or any(totals[key] for key in ["failures", "errors", "skipped"]):
            raise RuntimeError("Unit tests incomplete: " + str(totals))
        report["unitTests"] = totals
        report["liveChecks"] = live_checks() if options.live else []
        if options.live:
            print("RUN: multi-file Spring Boot live verification", flush=True)
            print(command([sys.executable, str(ROOT / "scripts/verify-project.py")], timeout=1200), end="", flush=True)
            project_report = json.loads((ROOT / "worker/target/project-live-report.json").read_text(encoding="utf-8"))
            if project_report.get("status") != "PASS" or project_report.get("startedAtEpoch", 0) < report["startedAtEpoch"]:
                raise RuntimeError("Project live report is missing, stale or failed")
            report["projectLiveChecks"] = project_report["checks"]
        report["status"] = "PASS"
    except Exception as error:
        report["status"] = "FAIL"
        report["error"] = str(error)
        raise
    finally:
        report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("PASS:", "build, tests and live execution" if options.live else "build and unit tests", flush=True)
    print("Report:", report_path)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("FAIL:", error, file=sys.stderr)
        sys.exit(1)
