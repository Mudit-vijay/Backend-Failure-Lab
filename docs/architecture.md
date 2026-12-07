# Architecture and boundaries

## Intended three-service system

```mermaid
flowchart LR
    Browser[React frontend] -->|Submit and read results| API[Java middleware]
    API <--> DB[(PostgreSQL)]
    Worker[Java worker on Ubuntu laptop] -->|Outbound claim, renew and upload| API
    Worker --> Container[Disposable Docker execution container]
    Worker <--> Local[(Private local recovery state)]
```

The browser will never receive Docker access or worker credentials. The middleware will own job state and completion. The worker will execute a fixed lab contract; submitted code will not choose shell commands, build plugins or grading rules. Base URLs, image references and environment-specific paths will be configurable so a future Linux VM can use the same worker code.

## Implemented local multi-file project model

Each lab supplies a versioned, platform-owned base project and a lab.yaml manifest defining editable source paths and replacement size limits. LabManifest loads a strict, bounded YAML document using SafeConstructor, forbidding duplicate keys, unsafe object tags and collection aliases. It rejects unknown/missing fields, duplicate or invalid paths, unsupported assessments and unreasonable limits. Learners can inspect the provided project but can modify only the listed files. A submission contains complete replacement text for its changed allowed files; it does not upload an arbitrary project or a patch to execute.

The worker loads the pinned base, creates a private workspace and applies validated replacements. It rejects absolute paths, traversal, symlinks, unlisted files, unsupported lab versions and oversized inputs. The manifest requires unique editable paths. The middleware submission API validates registered policy, protected/duplicate paths, exact Unicode source, encoded/decoded byte limits and immutable configuration identity. It stores a worker-compatible assembled source fingerprint; the worker still independently validates its own inputs. File deletion, renaming and new paths are unsupported.

The platform owns the POM, dependencies/plugins, application configuration, launch arguments and assessment. It clean-builds the assembled project using an approved offline SDK and a fresh temporary project directory. Transferring changed files reduces payload size; those files do not execute independently and incremental compilation is not implemented.

The Spring Boot failure lab starts the assembled application and assesses it through a separate trusted HTTP probe container. The application uses network none; the probe shares that container's network namespace to reach loopback, with a separate PID/filesystem namespace and UID. No host port, internet route, source mount or Docker socket is exposed to the probe. The host computes verdicts from complete observations; application stdout cannot supply a pass. Build, readiness and probe execution have separate bounded deadlines and diagnostics.

Implemented classes: LabDefinition (base identity/editable paths), ProjectWorkspace (validation/assembly/snapshot fingerprint), ProjectLabRunner (build/start/probe/cleanup orchestration), HttpAssessment (trusted host verdicts), ProjectReport (diagnostics/tests), and WorkerState (private local state/lock/quarantine shared by both profiles). Durable local recovery is implemented through AttemptJournal, DurableFiles, StateCodec, AttemptStore and WorkerRecovery. Live process-kill/restart verification passed on 6 December 2026; see [recovery](worker-recovery.md).

The two-file Java check and hardcoded replacement byte limits have been removed. YAML may select any existing Java source under src/main/java within fixed system ceilings, while the base fingerprint still protects the authored project. Reports identify both the base and exact YAML configuration fingerprint. A policy change can therefore be distinguished even when the base and replacement bytes are unchanged. Published lab policy/contract changes should receive a new lab version; the shipped v1 policy remains the original two editable files. YAML cannot implement a new grader: only the explicitly supported spring-idempotency assessment profile is accepted today.

The original run --source command still accepts one Main.java. The new run-project command explicitly selects a trusted lab root and a directory of allowed replacements. Both are operator CLI inputs, not remote learner API parameters. SDK image labels bind the lab/base/schema and its image ID is pinned for the attempt. Local multi-file verification precedes middleware and React.

## Implemented first increment

`WorkerMain -> WorkerConfig -> JavaLabRunner -> DockerClient -> ProcessRunner`.

- WorkerMain parses `help`, `doctor` and `run --source PATH`, prints outcomes and chooses exit codes.
- WorkerConfig reads trusted operator settings. RunReport defines observable assessment outcomes.
- ProcessRunner executes argument lists without a shell, concurrently drains output, and bounds time/output.
- JavaLabRunner snapshots at most 64 KiB of UTF-8 Main.java, checks the fixed lab contract, controls the container and confirms cleanup.
- DockerClient supplies fixed Docker lifecycle commands and requires matching attempt ownership before removal.

The worker has no HTTP listener and no SQL database; the separate middleware now has local submission admission and PostgreSQL storage. It uses a private local directory for a process lock, temporary source snapshots and a quarantine marker if cleanup cannot be confirmed. It now persists resource intent/journal checkpoints and immutable assessment/outbox reports. WorkerRecovery reconciles before new execution. Remote delivery remains later work; local acknowledgement does not imply server acceptance.

## Middleware database — admission migrated, execution ownership planned

- lab_versions: fixed contract identity and starter location.
- jobs: owner, immutable lab/source identity, submission idempotency key and status.
- job_files: source snapshot owned by a job.
- job_attempts: job, worker, epoch, renewable ownership and expiry.
- attempt_results: immutable accepted report and digest per attempt.
- completions: one completion per owner and lab version.

Flyway V1/V2 now implement the admission subset: users, lab_versions, lab_files, jobs, job_files and admission_lock, with PostgreSQL constraints, immutable snapshots and queue expiry. Attempts, worker leases, accepted reports and completions in the target list remain planned. See [implemented submission design](middleware-submissions.md) and [middleware contract](../middleware/README.md).

The planned database-lab adapter supports learner-owned hosted PostgreSQL providers first. The current hello and Spring idempotency labs have no database and accept no database credentials. Other database engines are later work.
