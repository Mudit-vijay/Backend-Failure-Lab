# First-increment verification — 27 November 2026

This first section is a historical record of the initial smoke runner. The multi-file profile's newer verification is recorded below.

Verified inside the existing Ubuntu WSL distribution using Java 21 and Docker Desktop. This is a newly written implementation; only the existing approved Temurin Java image and development tools were reused.

Command: `python3 scripts/check.py --offline --live`.

- Maven compilation and JAR packaging passed.
- All 15 unit tests passed, with zero failures, errors or skips. They cover bounded subprocess pipes/time/output, source validation, grading, configuration portability and cleanup ownership/failure handling.
- Six real Docker fixtures passed: expected output -> PASSED; wrong output -> TEST_FAILED; broken Java -> COMPILATION_FAILED; thrown exception -> RUNTIME_ERROR; infinite loop -> TIMED_OUT; output flood -> OUTPUT_LIMIT_EXCEEDED.
- Every fixture reported successful cleanup, left no source workspace, and the container ID inventory before/after the live suite matched. No unrelated containers were stopped or removed.
- The packaged CLI's doctor command confirmed Docker connectivity and the approved cached image.

The first offline build found one uncached Maven test dependency. A normal Maven build resolved it from Maven Central, after which the final offline verification passed. No runtime service, paid resource or remote database was provisioned. Docker Desktop was started for verification and remains running; the execution test containers were removed.

The machine-readable report is worker/target/check-report.json (ignored build output). At that milestone, these tests established the smoke worker only; they did not establish Spring Boot, middleware, PostgreSQL, React, durable restart recovery, leases or anonymous-code isolation.

## Multi-file Spring Boot v1 — 30 November 2026

The fresh bfl-project-sdk:1 image was built from Temurin Java 21, a SHA-512-verified Maven 3.9.9 distribution and the fixed Spring Boot 4.1.3 base. Runtime project packaging succeeded offline in a read-only-root container. Its source workspace contained all seven Java files and application resources, with two learner replacements in the reference case. Maven compiled all seven sources, packaged the application and skipped in-project tests; the separate trusted probe/host grader performed actual behavioral assessment.

Final maintained command: `python3 scripts/check.py --live`.

- 31 unit tests passed with zero failures, errors or skips. Added coverage includes source assembly/fingerprints, protected paths, traversal, symlinks, UTF-8 byte limits, immutable snapshots, changed-base rejection, observation completeness, concurrency/conflict verdicts, shared local locking and persistent quarantine.
- All six original real Java execution fixtures still passed after sharing the local state guard between profiles.
- Seven real project scenarios passed: broken starter -> TEST_FAILED; two-file reference -> PASSED with all seven requirements satisfied; incomplete one-file fix -> TEST_FAILED; broken Java -> COMPILATION_FAILED; application initialization failure -> STARTUP_FAILED; attempted POM edit -> INVALID_INPUT; wrong SDK/base identity -> INFRA_ERROR.
- Each actual project assessment confirmed container/workspace cleanup. The before/after container inventory matched, preserving unrelated containers. No database or host-published application port was used.
- The Java worker continues to run on the existing laptop. No cloud service or paid resource was created.

Machine-readable evidence is worker/target/check-report.json and worker/target/project-live-report.json. Source changes are restricted to the two published paths. Runtime builds do not fetch dependencies; trusted one-time SDK construction requires network access.

The current implementation still has no middleware, browser submission flow, database queue, durable attempt journal/result outbox or automatic restart recovery. The local operator profile is not qualified for anonymous untrusted code, distributed idempotency or hosted database labs. These checks do not claim those capabilities.

## YAML policy migration — 30 November 2026

Replaced lab.properties with a strict lab.yaml schema. Editable source paths and per-file/total replacement limits are now lab-author configuration rather than a two-file Java check. The executable worker JAR bundles SnakeYAML 2.7; SafeConstructor and bounded loader options reject arbitrary object tags, duplicate keys, collection aliases and excessive nesting. Domain validation rejects unsupported assessments, unknown/missing fields, incorrect types, duplicate/missing/protected paths and limits outside fixed system ceilings. The published v1 lab retains its original two editable paths.

The maintained `python3 scripts/check.py --live` passed 40 unit tests, six original Java execution scenarios and nine real project scenarios. New live evidence: a temporary YAML manifest authorizes three files; the replacement service calls a matches method added to the third file, so all three replacements are required for that reference to compile and pass the seven behavioral tests. A temporary 32-byte YAML file limit correctly rejects the normal reference before execution. Published lab/base files were not changed by these fixtures. Owned containers and source workspaces were removed, and before/after container inventories matched.

The SDK tool now delegates manifest validation to the packaged worker's lab-info command. `python3 scripts/build-project-sdk.py --validate-only` passed without downloads or Docker operations. A subsequent offline Maven verify checks rebuilding the standalone shaded JAR; fresh JAR creation prevents previously bundled dependency classes being re-shaded on incremental builds. Project reports now include the exact YAML configuration fingerprint in addition to base and source identities.

No SDK image rebuild or application-base change was required for this configuration-only migration. The unchanged base/image fingerprint still matches. The three-file demonstration uses a private temporary policy rather than silently changing the shipped v1 editable contract. Future middleware must persist/validate the configuration identity; no remote configuration submission is implemented.
