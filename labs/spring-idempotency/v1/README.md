# Spring Boot idempotency lab — multi-file v1

This lab is implemented as a local operator profile. It is a complete Java 21 / Spring Boot 4.1.3 application with seven Java source files. Its published lab.yaml currently makes two intentionally broken files editable:

- src/main/java/bfl/lab/OrderService.java
- src/main/java/bfl/lab/IdempotencyStore.java

Everything else, including pom.xml, controller, DTOs, application configuration, build scripts, dependencies and assessment, is platform-owned. Learners submit complete replacement contents for selected files, not an arbitrary project or executable patch. A change can replace one or both editable files; an empty changes directory evaluates the starter. Renames, deletions and new paths are unsupported.

The worker itself is not limited to two files. A lab author can choose additional existing business-logic Java paths and per-file/total limits in YAML. Preserve published v1 policy; introduce a new lab version when expanding its assessment/editable contract. See [YAML configuration](../../../docs/lab-configuration.md).

## Build the approved SDK once

In Ubuntu, from the repository root:

```bash
mvn -f worker/pom.xml verify
python3 scripts/build-project-sdk.py
```

SDK setup downloads a Maven 3.9.9 archive from Maven Central, verifies its SHA-512 checksum, and downloads the fixed project's dependencies/plugins during image construction. It uses no host Maven repository, tokens or application secrets. Runtime builds are offline and do not download images or dependencies.

lab.yaml binds the lab ID, assessment profile, exact base fingerprint, editable paths and replacement limits. The SDK builder asks the packaged worker's lab-info command to validate that manifest; it does not regenerate YAML or hardcode filenames. Use `python3 scripts/build-project-sdk.py --validate-only` to check it without downloads or Docker. The SDK carries matching base/schema labels; the worker resolves its tag to an immutable local image ID for both containers. If an operator changes the trusted base, inspect/version it, update its declared fingerprint deliberately, and rebuild the SDK. Policy-only changes keep the same base digest but have a different configuration fingerprint in reports.

## Run an assessment

The reference directory demonstrates a submission changing both approved files:

```bash
java -jar worker/target/bfl-worker.jar run-project \
  --lab-root labs/spring-idempotency/v1 \
  --changes labs/spring-idempotency/v1/solutions/reference
```

For your own solution, create a directory with those same project-relative paths. Supply only the files you changed. The worker fills in the other source and resource files from the pinned base. Preserve the declared Java package and public methods; incompatible changes produce compiler diagnostics.

To evaluate the broken starter, supply an existing empty directory as --changes. Do not pass the full base directory as changes: its protected POM/controller are intentionally rejected.

## Execution and trusted assessment

1. Validate the manifest, base fingerprint, allowed file paths and source byte limits.
2. Snapshot the complete assembled project in a private workspace; record a canonical source fingerprint.
3. Create a restricted build/application container with a read-only source mount, no external network, two CPUs, 768 MiB RAM and a 256 MiB temporary filesystem.
4. Copy the assembled source into that container's temporary filesystem and run the fixed offline Maven package command. This is a fresh project build, not independent execution of changed files.
5. Launch the packaged Spring Boot JAR on loopback, with no host-published port.
6. Create a separate read-only probe container sharing only the application's network namespace. It has a separate process/filesystem namespace and UID, no source mount or Docker socket, and no independent route to the internet. It waits up to 40 seconds for readiness and gathers bounded HTTP observations.
7. The host validates the complete observation protocol and computes the seven named behavioral results. Application stdout cannot supply verdicts. Trusted means grading integrity, not that test source is secret.
8. Remove the probe before the application container, verify ownership and absence, and remove the workspace. Unconfirmed local cleanup quarantines the worker.

Maven compilation gets 120 seconds; the full probe command gets 65 seconds including readiness. Each command captures at most 64 KiB combined output. A failed startup includes up to 16 KiB of application log where available. The application container has a 300-second fallback lifetime, which does not replace confirmed removal.

In-project Maven tests are intentionally skipped because the actual assessment is external. A missing offline dependency/plugin is infrastructure failure; a learner Java compilation error is COMPILATION_FAILED. STARTUP_FAILED has CLI exit code 15.

Maven may emit a Jansi native-console warning because the container's temporary filesystem is not executable. The observed build falls back successfully; command exit status and validated behavioral results determine the outcome, not whether diagnostics contain the word "failed". The mount restriction is not relaxed for console coloring.

## Behavioral contract

| Test | Requirement |
|---|---|
| create_order | Valid request returns an order UUID |
| replay_same_key | Same key and payload return the original order |
| conflict_without_mutation | Conflicting reuse returns 409 without replacing the original |
| original_after_conflict | Original request still returns its original order after the conflict |
| independent_keys | Different keys create different orders |
| concurrent_retries | Sixteen simultaneous requests for one key create one order |
| invalid_input_no_write | Missing/blank keys, empty items and nonpositive quantities return 400 without changing state |

This is one running application instance using in-memory state. Application restart durability, distributed replicas, hosted PostgreSQL, browser submissions and anonymous-code isolation are not established by this lab. Durable worker recovery is implemented separately; its live process-kill/restart checks passed on 6 December 2026 (see docs/worker-recovery.md).

## Verify

```bash
python3 scripts/check.py --live
```

The maintained gate runs both the original Java smoke scenarios and scripts/verify-project.py. In addition to the broken starter, two-file reference, incomplete fix, compiler/startup failures and protected-input checks, it authors a temporary three-file YAML policy and compiles a cross-file solution using it, plus a policy with a deliberately small file limit. The published v1 base/policy is not modified by these fixtures. Temporary state is separate from normal worker state; failures preserve project-check evidence rather than pruning containers.
