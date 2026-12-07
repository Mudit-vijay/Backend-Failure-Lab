# Backend Failure Lab

A fresh rebuild by Mudit Vijay. Developers will edit broken Java backend labs in a React browser workspace, submit to Java middleware, and receive assessments from a Linux worker running on the owner's laptop.

For the complete implemented/planned system design and a shareable AI-development handoff, see [system design](docs/system-design.md) and [Claude handoff prompt](docs/claude-handoff.md).

Development conventions are in [AGENTS.md](AGENTS.md), with scoped instructions under worker/, labs/ and scripts/. Reusable repository skills cover [BFL development](.agents/skills/bfl-development/SKILL.md), [worker/recovery development](.agents/skills/bfl-worker-development/SKILL.md) and [code explanation](.agents/skills/bfl-code-explanation/SKILL.md). These files guide work; they do not execute checks or grant publishing/deployment permission.

## What exists today

The worker has two local operator-only profiles: a single-file hello-Java smoke lab and a **multi-file Spring Boot idempotency lab**. The project profile assembles a pinned base with replacements for selected Java files, builds the whole project offline, starts the application, grades behavior through a separate trusted HTTP probe, and confirms owned cleanup. See the [multi-file lab guide](labs/spring-idempotency/v1/README.md).

Durable attempt journals, resource intents, saved assessment reports, a local outbox and restart reconciliation are now implemented for both profiles. See [worker recovery](docs/worker-recovery.md). Verified on 6 December 2026 with 56 unit tests, six Java scenarios, nine project scenarios and eight live recovery/outbox scenarios. These are process-interruption tests, not physical power-cut tests. The [middleware admission increment](middleware/README.md) now implements a local-operator submission API, PostgreSQL/Flyway queue storage, owner-scoped reads, idempotent retries, bounded admission and queued-job expiry. Its three unit and twelve real PostgreSQL/HTTP integration tests passed on 7 December 2026. Worker claims/leases, accepted results, public learner authentication and React remain **not implemented**; the worker still runs through its local CLI. See [submission system design](docs/middleware-submissions.md).

## Run the first increment

Start Docker Desktop with Ubuntu WSL integration. In Ubuntu:

```bash
cd /mnt/d/Backend-Failure-Lab
mvn -o -f worker/pom.xml verify
java -jar worker/target/bfl-worker.jar doctor
java -jar worker/target/bfl-worker.jar run --source labs/hello-java/v1/starter/Main.java
```

The build uses cached Maven plugins and JUnit on this laptop. On a fresh computer, omit `-o` for the first Maven build so dependencies can download. Java 21 and Maven are required. Maven itself is not bundled in this increment.

Execution requires the locally cached `eclipse-temurin:21-jdk-jammy` image. Runs never pull images automatically. If missing, the operator must explicitly obtain/approve it before running a lab. No paid service is used.

Run the full local development gate:

```bash
python3 scripts/check.py
python3 scripts/check.py --live
```

Build the project SDK once before using the multi-file profile or full live gate:

```bash
mvn -f worker/pom.xml verify
python3 scripts/build-project-sdk.py
java -jar worker/target/bfl-worker.jar run-project \
  --lab-root labs/spring-idempotency/v1 \
  --changes labs/spring-idempotency/v1/solutions/reference
```

The lab author controls editable source paths and replacement size limits through [lab.yaml](labs/spring-idempotency/v1/lab.yaml). The engine has no fixed two-file assumption. Validate a manifest without Docker or downloads using `java -jar worker/target/bfl-worker.jar lab-info --lab-root labs/spring-idempotency/v1`. See [YAML configuration](docs/lab-configuration.md). The worker JAR bundles its safe YAML parser; no separate library setup is needed when running it.

The live option runs both Java smoke fixtures and real Spring Boot project assessments/rejection cases in isolated local workspaces. It does not modify unrelated containers or any database. See [worker usage](worker/README.md), [architecture](docs/architecture.md), [roadmap](docs/roadmap.md) and [code walkthrough](docs/first-increment.md).

Source publication and public execution are separate decisions. This implementation is not qualified to run anonymous strangers' code on a personal laptop.
