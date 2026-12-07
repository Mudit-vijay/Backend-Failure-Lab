# Backend Failure Lab — system design and implementation handoff

Prepared 2 December 2026; local recovery updated 6 December and middleware admission updated 7 December 2026. Repository: https://github.com/Mudit-vijay/Backend-Failure-Lab

Reviewed implementation baseline: `ef45f0d9a2cb81146e9fe18175da955c347161bb`. That commit is the published execution baseline. The local, uncommitted 6 December recovery increment adds durable journals, reports/outbox and restart reconciliation; its full offline/live verification passed on 6 December 2026. The recovery guide describes that extension. A further local middleware increment implements PostgreSQL admission and submission idempotency; see [its implemented contract](../middleware/README.md) and [database/flow design](middleware-submissions.md). Other proposed work is explicitly labeled. Check the actual checkout before implementing anything: a later commit may change the details below. This document is not evidence of a deployed frontend, middleware or database.

## 1. Product and constraints

Backend Failure Lab (BFL) is an educational platform for fixing deliberately broken backend applications. A learner inspects a complete project, edits selected business-logic files, submits replacements, and receives compilation diagnostics and trusted behavioral assessment.

The owner, Mudit Vijay, focuses on architecture/database design and learning the important implementation decisions. Implementation has been developed with OpenAI Codex. Prefer understandable increments and concrete success/failure examples over an opaque rewrite.

Decisions to preserve:

- Java 21 and Spring Boot labs first; React is the intended frontend.
- The worker initially runs on the owner's laptop in Ubuntu/WSL with Docker Desktop. Do not replace this with mandatory cloud hosting or a learner-installed runner.
- Keep paths, API addresses, identities and approved images configurable so a future Linux VM can run the same worker business logic.
- No paid infrastructure or service has been authorized. Existing laptop resources are finite; do not promise unlimited free public execution.
- Lab-author YAML selects existing editable business-logic Java files. The engine must not impose a two-file assumption.
- Do not accept arbitrary uploaded projects, dependencies, build plugins, shell commands, file deletion or path renaming.
- Learner-owned hosted PostgreSQL is the intended future database-lab direction, not Supabase-only. It is not implemented or required by the current labs.

## 2. Implementation status

| Area | Status at reviewed baseline |
|---|---|
| Local Java worker CLI | Implemented |
| Single-file hello-Java smoke profile | Implemented |
| Multi-file Spring Boot idempotency lab | Implemented |
| Safe YAML manifest, configurable editable paths/limits | Implemented |
| Offline project build, separate HTTP probe, host grading | Implemented |
| Per-state-directory lock, ownership-checked cleanup, quarantine marker | Implemented |
| Durable attempt journal, local result outbox and restart recovery | Implemented locally; live process interruption/restart verification passed 6 December 2026 |
| Middleware application / HTTP worker API | Submission admission and owner-scoped status API implemented; worker API remains planned |
| PostgreSQL schema, Flyway migrations, queue, leases | Admission schema/immutable queue/expiry implemented and tested; attempts, leases/results/completion remain planned |
| React editor, login, polling UI | Not implemented; frontend/ contains a planning README. The separate local-operator submission API is implemented |
| Learner database credentials / hosted PostgreSQL adapter | Not implemented |
| Anonymous or multi-tenant execution qualification | Not implemented |

The original December target dates in roadmap.md are historical targets, not proof of delivery. Public source availability does not imply public execution readiness.

## 3. Intended three-service architecture

Browser and worker-to-middleware arrows remain future integration. Local CLI commands invoke the worker directly; a separate local middleware API can now validate and queue submissions but does not dispatch them.

```mermaid
flowchart TB
    Learner[Developer]
    subgraph Frontend[React frontend - planned]
        Editor[Lab viewer and approved-file editor]
        Client[Submission state and API client]
        Viewer[Job status and assessment results]
        Editor --> Client
        Client --> Viewer
    end
    subgraph Middleware[Java middleware - admission implemented, execution API planned]
        Auth[Authentication and role checks]
        Admission[Validation and idempotent admission]
        Queue[Transactional claims and leases]
        Results[Report acceptance and completion]
        Sweep[Expiry and retention sweeper]
    end
    DB[(PostgreSQL - admission schema implemented)]
    subgraph Laptop[Ubuntu Linux worker on owner laptop]
        Worker[Implemented local worker]
        App[Build and application container]
        Probe[Separate trusted HTTP probe container]
        State[(Private local state)]
        Worker --> App
        Worker --> Probe
        Probe -->|Shared loopback network namespace| App
        Worker --> State
    end
    Learner --> Editor
    Client -->|HTTPS submit and read| Auth
    Auth --> Admission
    Auth --> Queue
    Auth --> Results
    Admission --> DB
    Queue --> DB
    Results --> DB
    Sweep --> DB
    Worker -->|Future outbound claim, renew and upload| Auth
    Results -->|Owner-scoped reads| Viewer
```

Responsibilities:

- Frontend: explain labs, expose allowed files, manage immutable submission retries, and render escaped results. It never receives worker credentials or Docker access.
- Middleware: own authenticated admission, immutable submissions, execution ownership, accepted results and completion. It never compiles or runs learner code.
- Worker: assemble a pinned project, build/run/assess it, control owned resources and eventually reconcile durable work after interruption. It does not own authoritative account progress.

Future workers poll outward; no public inbound execution port or home-router forwarding is required. Currently there is no worker HTTP listener and no polling client.

## 4. Implemented local execution design

### Entry points

Run inside Ubuntu from the repository root. The local Windows checkout is D:\Backend-Failure-Lab; its usual WSL mount is /mnt/d/Backend-Failure-Lab. Do not hardcode that path into runtime logic.

```bash
mvn -f worker/pom.xml verify
java -jar worker/target/bfl-worker.jar doctor
java -jar worker/target/bfl-worker.jar lab-info --lab-root labs/spring-idempotency/v1
python3 scripts/build-project-sdk.py --validate-only
python3 scripts/build-project-sdk.py
java -jar worker/target/bfl-worker.jar run-project \
  --lab-root labs/spring-idempotency/v1 \
  --changes labs/spring-idempotency/v1/solutions/reference
```

The one-time SDK build needs network access for a checksum-verified Maven archive and fixed Maven dependencies. Assessments use cached images/dependencies and do not pull/download replacements automatically. Build the worker before calling the SDK tool: it delegates YAML validation to the packaged worker's lab-info command.

### Class map

All paths below are relative to worker/src/main/java/io/github/muditvijay/bfl/worker/.

| Class | Responsibility |
|---|---|
| WorkerMain | Command parsing, delegation, human-readable report and exit codes |
| WorkerConfig | Trusted Docker executable, smoke image and private state-root settings |
| LabManifest | Strict safe YAML parsing and policy validation |
| LabDefinition | Load/fingerprint the base and validate existing editable paths |
| WorkerState | Non-root Linux checks, private permissions, local lock and quarantine |
| ProjectWorkspace | Validate replacements, assemble immutable source snapshot and remove owned workspace |
| ProjectLabRunner | SDK verification, build/start/probe orchestration and cleanup |
| DockerClient | Bounded Docker commands and verified ownership before removal |
| ProcessRunner | Shell-free argument lists, concurrent pipe draining, deadlines and bounded output |
| HttpAssessment | Validate probe observations and compute seven behavioral verdicts |
| ProjectReport | In-memory project identity, diagnostics, tests, outcome and cleanup data |
| JavaLabRunner | Retained one-file smoke execution profile |
| RunReport | Smoke report and shared assessment outcome enum |

labs/spring-idempotency/v1/sdk/Probe.java is a separate trusted program embedded in the SDK image, not code supplied by the learner.

### Project assembly and YAML

Each lab has base/, lab.yaml, SDK setup files and optional reference solutions. Only replacements for listed existing Java paths under src/main/java are accepted. The learner does not replace the manifest, POM, build scripts, image, application resources or grader. A future lab author may list additional controller/domain/service files when relevant to its contract.

```yaml
schemaVersion: 1
labVersionId: spring-idempotency-v1
assessment: spring-idempotency
baseSha256: ed09fca0ca28d59ae2ed9e0b64b9efea04b1d52e44a74a4892163841477caf92
editableFiles:
  - src/main/java/bfl/lab/OrderService.java
  - src/main/java/bfl/lab/IdempotencyStore.java
limits:
  maxFileBytes: 65536
  maxSubmissionBytes: 131072
```

That base hash belongs to the shipped project only. The shipped v1 policy retains two files; a real three-file variant is exercised by verification. YAML can list 1–64 existing paths. Hard ceilings are 1 MiB per replacement and 4 MiB total, with lower lab-specific limits enforced at both directory reads and assembly. The base separately has fixed file/size/depth/entry caps.

SnakeYAML SafeConstructor loads one bounded manifest, rejecting unsafe object tags, duplicate keys, collection aliases, wrong types, unknown/missing fields and unreasonable limits. Currently only assessment: spring-idempotency is implemented. Adding another YAML assessment name does not create a grader.

An attempt snapshots all base files plus allowed replacements. It clean-builds the complete project; it does not compile changed files independently. The current input is a local directory of replacement files, not an HTTP patch format.

### Identity and reproducibility

- Base SHA-256: SHA-256 of sorted project-relative paths + NUL + each file's UTF-8 SHA-256 + newline.
- Configuration SHA-256: hash of the exact YAML text; comments/formatting changes also change it.
- Source SHA-256: the same canonical project fingerprint applied to the assembled base plus replacements.
- Image: lab/base/schema labels are checked, then the actual local image ID is pinned for both containers during the attempt.

The expected base/configuration is platform-owned. A hash by itself is not authentication. Preserve LF line endings: .gitattributes exists so a Windows clone does not invalidate source fingerprints.

Version published policy, base or assessment-contract changes. Future jobs must pin all relevant identities rather than silently using the latest lab files.

### Execution, networking and resources

The application container has network none. The separate probe uses --network container:APPLICATION, giving it access to that same loopback interface but not an independent internet route. There are no host-published ports. The probe has its own process/filesystem namespace and UID, no source mount and no Docker socket.

Both containers use read-only roots, dropped capabilities, no-new-privileges, non-root execution, bounded tmpfs, CPU/RAM/PID limits and attempt ownership labels. These are operator-demo controls, not proof of safe anonymous execution.

| Control | Current project profile |
|---|---|
| Application container | 2 CPUs; 768 MiB RAM; no extra swap; 256 PIDs; 256 MiB tmpfs |
| Probe container | 2 CPUs; 192 MiB RAM; no extra swap; 128 PIDs; 32 MiB tmpfs; JVM active CPU count 1 |
| Offline build deadline | 120 seconds |
| Readiness wait | 40 seconds inside probe execution |
| Full probe command deadline | 65 seconds, including readiness |
| Command output | 64 KiB combined stdout/stderr capture per command |
| Application log excerpt | Up to 16 KiB |
| Application container fallback lifetime | 300 seconds; stopping is not removal |

Maven's in-project tests are skipped intentionally. A separate probe emits bounded HTTP observations; the host computes verdicts. Missing, duplicate or invalid observations cannot award a pass. Application stdout cannot impersonate probe output. Trusted grading means integrity, not secrecy of the public test source.

Seven requirements: create_order, replay_same_key, conflict_without_mutation, original_after_conflict, independent_keys, concurrent_retries (16 released request tasks), invalid_input_no_write.

The lab uses one application instance and in-memory storage. It does not establish distributed idempotency, restart persistence or database transactions.

### Outcomes and cleanup

RunReport.Outcome currently includes PASSED, TEST_FAILED, COMPILATION_FAILED, RUNTIME_ERROR, TIMED_OUT, OUTPUT_LIMIT_EXCEEDED, STARTUP_FAILED and INFRA_ERROR. Keep these separate from subprocess status: EXITED with code zero only means a command succeeded.

The runner removes the probe before the application, checking attempt labels and exact IDs and confirming absence through successful Docker queries. Failure to query Docker is not proof of absence. Unconfirmed cleanup must not yield PASSED; it quarantines the worker. A local lock allows one run per state directory, not coordination across machines.

Current local state contains a stable state ID, lock/quarantine, revisioned attempt journals, durable assessments, finalized report/outbox files and temporary workspaces. ProjectReport is serialized into bounded local YAML evidence; the CLI still prints it. New local runs reconcile unfinished attempts without rerunning source. Ordinary finally blocks do not run after every SIGKILL, OS crash or power loss, so intents and atomic forced checkpoints provide the recovery basis. Live process-kill/restart verification passed on 6 December 2026; see [worker recovery](worker-recovery.md).

## 5. Target middleware and database — admission subset implemented

Use Java 21 / Spring Boot, PostgreSQL and Flyway. The middleware database is the control plane, separate from any future learner-owned practice database. Executable admission migrations and a local operator service now exist under middleware/. The tables/transaction/API lists below remain the broader target: only POST /v1/jobs, GET /v1/jobs/{id}, GET /v1/labs, submission snapshots/idempotency and queued expiry are implemented. Consult [the admission contract](../middleware/README.md) for exact current fields, limits and statuses. No hosted deployment is claimed.

### Logical entities

Names/columns below describe the complete target, not a transcription of the current admission-only schema. Current jobs have QUEUED/EXPIRED states and no attempt reference yet. The implemented schema adds registered base-file digests (lab_files) and an admission mutex; see [current database design](middleware-submissions.md).

| Entity | Main fields / constraints |
|---|---|
| users | id UUID PK, auth_subject UNIQUE, minimal display/account metadata; derive identity from authentication |
| lab_versions | id PK, base_sha256, configuration_sha256, assessment_profile, approved SDK identity and published metadata; immutable published versions |
| jobs | id UUID PK, owner_id FK, lab_version_id FK, idempotency_key, submission_fingerprint, expected_source_sha256, status, current_attempt_id, created/expiry timestamps; UNIQUE(owner_id, idempotency_key) |
| job_files | job_id FK, relative_path, replacement_content, content_sha256; composite PK(job_id, relative_path); immutable input snapshots |
| workers | id PK, authenticated principal, allowed trust tier/capabilities and operational metadata |
| job_attempts | id UUID PK, job_id FK, worker_id FK, attempt_number, worker_epoch, lease_token_hash, lease_expires_at, status, timestamps; UNIQUE(job_id, attempt_number) |
| attempt_results | attempt_id PK/FK, exact report bytes, result_sha256, bounded query projection, accepted_at; immutable acceptance identity |
| completions | owner_id FK, lab_version_id FK, accepted_attempt_id FK, completed_at; composite PK(owner_id, lab_version_id) |

An optional queue-control row/short transaction lock may simplify globally enforced quotas for a small pilot. Decide its exact use with contention tests, not by adding a second queue service by default.

```mermaid
erDiagram
    USERS ||--o{ JOBS : submits
    LAB_VERSIONS ||--o{ JOBS : selects
    JOBS ||--o{ JOB_FILES : owns_replacements
    JOBS ||--o{ JOB_ATTEMPTS : has_attempts
    WORKERS ||--o{ JOB_ATTEMPTS : owns_execution
    JOB_ATTEMPTS ||--o| ATTEMPT_RESULTS : has_accepted_result
    USERS ||--o{ COMPLETIONS : earns
    LAB_VERSIONS ||--o{ COMPLETIONS : identifies
    JOB_ATTEMPTS ||--o| COMPLETIONS : proves
```

Empty job_files is valid for evaluating a published starter. Source snapshots belong to jobs; execution results belong to attempts. Do not add many-to-many junction tables without a real many-to-many relationship.

### Transaction invariants

1. Admission validates owner, published lab identity, duplicate paths, path allowlist, encoded request size, decoded UTF-8 limits and quotas before atomically storing the job and replacements.
2. The same owner/key and identical payload return the existing job. The same key with another payload conflicts. Identical code with a new key is a deliberate new submission, not automatic deduplication.
3. Distinguish submission_fingerprint (canonical request identity) from the worker's assembled source fingerprint. Define and test the exact cross-language algorithm. Middleware can compute expected assembled fingerprints from registered base-file digests plus replacement digests without trusting a browser-provided final hash.
4. Claim atomically expires stale ownership, chooses a compatible queued job and assigns a unique attempt/worker epoch/lease. Enforce one live attempt per job and worker using database constraints and transactions.
5. Database time after lock acquisition is authoritative. Renew and result acceptance must check current attempt, authenticated worker, epoch, token and unexpired lease. Never revive expired ownership.
6. Accept one immutable report/digest per attempt. An identical retry returns its receipt; conflicting bytes cannot overwrite an accepted report. Completion is atomic with validated passing assessment and confirmed local cleanup.
7. Never hold a SQL transaction during compilation/execution. Do not claim exactly-once execution; design idempotent admission and fenced result acceptance.
8. Expire old queued jobs and expired leases even if the laptop is offline. Use a real sweeper plus appropriate lazy checks, not worker heartbeat alone.
9. Retention can purge raw source/diagnostics while preserving minimal idempotency/acceptance tombstones and completion credit. Bound storage explicitly.
10. Keep exact report bytes for hashing/reconciliation separate from any sanitized JSONB query projection; output may contain characters PostgreSQL JSONB cannot represent directly. Do not silently change bytes and keep the old digest.

The current_attempt_id reference must belong to that same job, not merely be any existing attempt ID. Define claim retry identity using the authenticated worker and epoch. If replaying the same successful claim response is supported, design secure lease-token replay explicitly: a token hash alone cannot reconstruct the original token. Avoid plaintext token persistence, and do not create a second assignment when a claim acknowledgement is lost. A hard maximum attempt lifetime must cap renewals so a worker cannot extend execution indefinitely.

Do not rely on owner-bypassing RLS as authorization. Service reads must scope the authenticated owner, migration/runtime privileges must be deliberate, and control-plane tables must not be exposed via a database provider's automatic public API.

### Proposed API surface

The submission, owner-scoped job status and lab-metadata routes below now exist for a configured local operator. Their exact tested contract is in middleware/README.md. All other routes remain proposed and need versioned contracts/tests before client integration.

| Actor | Method and path | Purpose |
|---|---|---|
| Learner/operator | GET /v1/labs | Published lab metadata |
| Learner/operator | GET /v1/labs/{id} | Starter and editable-file policy |
| Learner/operator | POST /v1/jobs | Immutable versioned submission with idempotency key and files[] replacements |
| Learner/operator | GET /v1/jobs/{id} | Owner-scoped status |
| Learner/operator | GET /v1/jobs/{id}/result | Retained accepted assessment |
| Learner/operator | GET /v1/me/progress | Server-authoritative completion |
| Worker | POST /v1/worker/claims | Claim a compatible job, or no work |
| Worker | POST /v1/worker/attempts/{id}/lease | Renew valid ownership |
| Worker | POST /v1/worker/attempts/{id}/result | Submit exact durable report and digest |
| Worker | POST /v1/worker/attempts/{id}/result-receipt | Reconcile lost acceptance acknowledgements |

Proposed local-demo defaults to evaluate: queue capacity 10, one active job per owner/worker, 120-second lease renewed around every 10 seconds, queued TTL 15 minutes, expiry sweep around every 15 seconds. Current admission defaults are queue capacity 10, queued TTL 15 minutes and a 15-second sweep, with lazy expiry on submit/status reads. One-active-job-per-owner, worker limits and all lease defaults remain proposals. Current JSON body limit is 2 MiB; per-lab decoded limits come from the registered policy. Choose hard attempt-lifetime, HTTP-body, result-size, per-owner rate and retention caps explicitly. JSON encoding size and decoded UTF-8 source size are different limits.

Do not expose filesystem lab-root paths, SDK tags, launch commands, trusted YAML or grader code as learner-controlled request fields. Centralize base URLs/route constants and keep worker credentials off the browser and out of learner containers.

## 6. Target end-to-end flow — proposed

```mermaid
sequenceDiagram
    actor Learner
    participant UI as React frontend
    participant API as Middleware
    participant DB as PostgreSQL
    participant W as Linux worker
    participant App as Application container
    participant P as Trusted probe container
    Learner->>UI: Edit approved source files
    UI->>API: Submit lab version, key and replacements
    API->>DB: Atomically admit immutable job
    API-->>UI: Job ID
    W->>API: Outbound compatible claim
    API->>DB: Assign attempt and renewable lease
    API-->>W: Pinned job input and ownership
    W->>W: Persist intent and assemble snapshot
    W->>App: Offline build and launch
    loop While valid ownership remains
        W->>API: Renew lease
        API->>DB: Check and extend ownership
    end
    W->>P: Run fixed observation program
    P->>App: Readiness and behavioral HTTP requests
    P-->>W: Bounded observations
    W->>W: Grade, confirm cleanup and save report
    W->>API: Upload report bytes and digest
    API->>DB: Atomically accept and update completion
    API-->>W: Matching receipt
    UI->>API: Read status and retained result
    API-->>UI: Owner's assessment
```

Compilation/test failure is a terminal assessment, not a reason to rerun source automatically. If execution ownership is lost, stop and clean up; an old worker may not award completion. Exact job states and new persisted schemas must be designed; do not confuse them with the implemented process-status or assessment-outcome enums.

## 7. Recovery and failure handling — implemented locally, process-recovery checks passed

The local recovery increment implements journals, intent checkpoints, immutable assessment/final report bytes, digest-checked pending/acknowledged delivery state, startup reconciliation and owned cleanup. It does not implement remote delivery/leases. The following principles continue to govern the later middleware integration:

- Persist immutable attempt/lab/base/configuration/source identity and resource intent before creation; checkpoint actual owned container IDs and phases afterward.
- Save an immutable bounded report and digest before upload. Keep delivery state until a matching accepted/stale receipt resolves it. Never rerun source merely because an acknowledgement was lost.
- On restart, inspect journals and actual Docker ownership, reconcile saved reports and clean only verified owned resources before claiming new work.
- Keep API tokens/lease credentials out of source mounts, journals, logs and report bodies. Define a narrowly fenced authenticated reconciliation contract rather than persisting raw lease secrets by accident.
- Preserve diagnostics on ambiguous failures. Quarantine for uncertain local resources; never equate a failed inspection with absence.
- Do not automatically requeue interrupted code until retry policy and side effects are explicitly designed. Server expiry is still required during laptop sleep/power loss.

| Failure | Current behavior / intended extension |
|---|---|
| Invalid source/path/YAML | Current worker rejects before execution |
| Compiler error | Current project reports COMPILATION_FAILED |
| App cannot become ready | Current project reports STARTUP_FAILED with available log |
| Infinite command/excess output | Current process budgets stop the command; runner cleans containers |
| Unconfirmed local cleanup | Current worker quarantines; never awards PASSED |
| Forced kill or power loss | Durable local reconciliation is implemented; live process-kill/restart suite passed on 6 December 2026; physical power-cut testing is not claimed |
| Lost browser submit response | Future UI must retry the same immutable key/payload |
| Expired lease | Future middleware expires; worker stops and stale result is rejected |
| Lost result receipt | Future worker reconciles durable report; no recompilation |
| Future learner DB cleanup fails | Warn/abandon/notify and retry remote cleanup later; do not quarantine an otherwise healthy local worker |

## 8. Frontend design — planned

Use React and a Java-aware browser editor. Show all lab files if useful, but only manifest-listed files are editable. Support instructions, changed-file drafts, submit, compilation/startup/test diagnostics and owner-scoped report retrieval.

Keep API transport separate from submission/polling state. Retain the exact key and payload after ambiguous submission; lock edits or maintain an explicit immutable submitted snapshot while resolving it. Fence late responses after identity/job changes and cancel old polling timers. Render server/source/log values as escaped text. Progress must come from accepted server records, never process exit or a browser-calculated passed flag.

Token persistence, draft persistence, full run history and user authentication need explicit product/retention decisions. A local operator token is not public learner authentication. A queued job does not prove that the laptop is online. Do not expose Docker or database credentials to the frontend.

## 9. Future hosted database labs — not part of current execution

Support hosted PostgreSQL providers first, not one vendor. Define encrypted credential transport/storage, approved reachable destinations/TLS, schema/role isolation per attempt, migrations, seeding/verification privileges and remote cleanup. A localhost URL supplied by a learner points to the worker's own loopback, not the learner's computer. Private/local database access would require explicit networking and is outside the initial adapter.

Do not create every lab's tables in one shared uncontrolled schema. Design repeatability, overlapping attempts and cleanup isolation before implementing Flyway migrations against learner accounts. Do not run tests on an actual learner database to satisfy a generic development gate. Remote cleanup failure alone must not disable local execution for everyone.

## 10. Verification and next work

Last recorded baseline verification, 30 November 2026: 40 unit tests, six Java live fixtures and nine Spring project fixtures passed. This is dated evidence, not proof of future changes. Tests include a real cross-file three-replacement solution and enforcement of a reduced YAML limit. The same published lab policy remains two files.

```bash
python3 scripts/check.py
python3 scripts/check.py --live
# Add --offline only when required Maven artifacts are already cached.
```

The live gate requires Docker, the approved Temurin image and explicitly built project SDK. It uses temporary fixture state, verifies cleanup and protects unrelated containers. Do not skip unavailable prerequisites and report a pass; report incomplete/failure honestly. Build output/reports remain ignored under worker/target/. The recovery status above reflects the full maintained gate run on 6 December 2026; other implementation boundaries remain as labeled.

Recommended order:

1. Preserve the verified local recovery behavior and rerun its maintained gate after lifecycle changes. Physical power-cut testing remains outside the recorded process-kill evidence.
2. Preserve the tested admission schema/contract; implement authenticated claim/attempt/lease/result-receipt ownership and its PostgreSQL migrations/tests. Local admission/idempotency/queued expiry are complete; execution ownership is not.
3. Connect outbound worker polling/lease/reconciliation to that actual service.
4. Build React against the implemented API and prove real passing/failing/compile/startup/recovery flows.
5. Add real authentication/invite admission and appropriate dedicated isolation before external learners.
6. Add new assessment profiles and hosted database labs as separately tested capabilities.

Do not rewrite the implemented runner or invent missing features as completed. Preserve working profiles, meaningful tests, immutable identities, safety boundaries, public-repository hygiene and the owner's preference for explanations of important decisions.
