"""One-time trusted SDK setup. Runtime assessments remain offline."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
MAVEN = "apache-maven-3.9.9-bin.tar.gz"
URL = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/" + MAVEN


def validated_lab(lab):
    jar = ROOT / "worker/target/bfl-worker.jar"
    if not jar.is_file():
        raise RuntimeError("Build the worker first: mvn -f worker/pom.xml verify")
    result = subprocess.run(["java", "-jar", str(jar), "lab-info", "--lab-root", str(lab)],
                            capture_output=True, text=True, timeout=30)
    if result.returncode:
        raise RuntimeError("Lab YAML validation failed; rebuild the worker if needed. " + result.stderr.strip())
    info = dict(line.split("=", 1) for line in result.stdout.splitlines())
    required = {"labVersionId", "baseSha256", "configurationSha256", "assessment", "editableFileCount", "maxFileBytes", "maxSubmissionBytes"}
    if info.keys() != required:
        raise RuntimeError("Worker lab-info contract mismatch; rebuild the worker")
    return info


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--image", default="bfl-project-sdk:1")
    parser.add_argument("--lab-root", type=Path, default=ROOT / "labs/spring-idempotency/v1")
    parser.add_argument("--validate-only", action="store_true", help="Validate YAML/base without downloads or Docker")
    options = parser.parse_args()
    lab = options.lab_root.resolve()
    info = validated_lab(lab)
    digest = info["baseSha256"]
    if options.validate_only:
        print("VALID YAML:", info["labVersionId"], "editable files:", info["editableFileCount"])
        return
    cache = lab / "sdk/.tooling"
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / MAVEN
    checksum = urllib.request.urlopen(URL + ".sha512", timeout=30).read().decode().split()[0]
    if not archive.exists() or hashlib.sha512(archive.read_bytes()).hexdigest() != checksum:
        print("Downloading Maven from Maven Central; verifying SHA-512", flush=True)
        temporary = archive.with_suffix(".download")
        try:
            with urllib.request.urlopen(URL, timeout=60) as source, temporary.open("wb") as target:
                while chunk := source.read(65536):
                    target.write(chunk)
            if hashlib.sha512(temporary.read_bytes()).hexdigest() != checksum:
                raise RuntimeError("Maven archive checksum mismatch")
            temporary.replace(archive)
        finally:
            temporary.unlink(missing_ok=True)
    docker = os.environ.get("BFL_DOCKER_BIN", "/usr/bin/docker")
    print("Building trusted SDK for base", digest, flush=True)
    subprocess.run([docker, "build", "--build-arg", "BFL_BASE_SHA256=" + digest,
                    "--build-arg", "BFL_LAB_ID=" + info["labVersionId"],
                    "--tag", options.image, str(lab)], check=True, timeout=900)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("SDK BUILD FAILED:", error, file=sys.stderr)
        sys.exit(1)
