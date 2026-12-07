# Durable local attempts, recovery and outbox

Implemented 6 December 2026. This is local worker infrastructure for both the hello and multi-file Spring Boot profiles. Remote middleware claims, leases and HTTP result delivery remain separate future work.

## Status and verification boundary

The full maintained `python3 scripts/check.py --offline --live` gate passed on 6 December 2026: 56 unit tests (zero failures, errors or skips), six Java execution scenarios, nine multi-file Spring Boot scenarios and eight live recovery/outbox scenarios. The recovery checks exercised forced SIGKILL, ordinary SIGTERM, restart cleanup, saved-assessment preservation, automatic startup reconciliation, repeated recovery and digest-checked acknowledgement. Container inventories matched before and after the suites. No SDK rebuild or learner database was used.

These checks establish the tested process-interruption behavior, not physical power-cut or storage-loss safety. Directory/file fsync plus atomic rename implement the intended Linux durability guarantees, subject to the underlying filesystem and hardware honoring them. Machine-readable evidence is in worker/target/check-report.json and worker/target/recovery-live-report.json (ignored build output).

## Private state layout

Default BFL_STATE_ROOT is ~/.local/share/bfl-worker inside Ubuntu, not a Windows-mounted directory.

```text
state-root/
  worker.lock                operating-system lock, not a busy flag based on file existence
  state-id                   stable UUID shared by journals and Docker ownership labels
  journals/<attempt>.yaml    versioned identity and resource-intent checkpoints
  assessments/<attempt>.yaml durable assessment before cleanup, when available
  outbox/<attempt>.yaml      immutable finalized report; journal records delivery status
  work-<attempt>/            private assembled source snapshot, removed after confirmed teardown
  QUARANTINED                optional: new execution blocked until safe reconciliation
```

All durable files are owner-only and state subdirectories owner-private. State parsing is bounded and uses safe YAML construction with duplicate keys and collection aliases rejected. Journals contain immutable attempt/profile/lab/base/configuration/source/image identity, revision, workspace name, resource names/components/IDs, phase, report digests and delivery state. Submitted source text and API credentials are not journal fields. Diagnostics in reports can contain application output: treat the private state as potentially sensitive.

## Resource lifecycle

1. Hold WorkerState's exclusive OS lock.
2. Initialize/validate the durable state identity; never silently invent a new identity beside existing journal evidence.
3. Reconcile unfinished journals before accepting a new local run. Validate completed report digests without rerunning assessments.
4. Atomically persist a PREPARING journal with deterministic workspace name before creating the workspace.
5. Persist each container's intended generated name/component before its Docker create command. Label containers with attempt, state identity and component.
6. Checkpoint the returned actual container ID, plus BUILDING/RUNNING/ASSESSING progress. If creation succeeded but its acknowledgement/checkpoint was lost, recovery can identify it by exact generated name plus all ownership labels.
7. Save the assessment bytes, force them, and checkpoint their digest before removing resources. Cleanup remains NOT_CONFIRMED in this candidate report.
8. Enter CLEANING, remove probe before application, verify ownership and absence through successful Docker queries, then remove only that attempt's workspace.
9. Create immutable final report bytes with localCleanup=SUCCEEDED, force them, and checkpoint COMPLETE/result digest/delivery=PENDING. A crash between report write and journal checkpoint is reconciled by exact byte comparison, not overwrite.
10. Keep the report until explicit matching acknowledgement. Existing reports are never rerun merely because they remain pending.

File writes use a private same-directory temporary file, FileChannel.force(true), ATOMIC_MOVE and parent-directory fsync. Unsupported atomic/directory durability operations fail instead of silently claiming success. Temporary incomplete writes are not parsed as committed journals. No source is re-executed during recovery.

## Recovery decisions

- An unfinished journal without a checkpointed assessment becomes INTERRUPTED after cleanup. It cannot earn a pass.
- A checkpointed assessment survives cleanup interruption. Recovery verifies its digest/attribution, confirms cleanup and finalizes that same assessment. A saved pass can be retained only after confirmed teardown; there is no inferred pass from an exited process.
- A finalized report's digest is checked; corrupt/missing evidence blocks new runs and is retained.
- Container queries must succeed. Match full container ID where persisted, exact name, attempt label, state label and component. A mismatch is never permission to delete.
- Owned workspace deletion is confined to its deterministic child under the locked state root; interior symlinks are unlinked without following their targets. A symlinked workspace root is refused.
- Unjournaled legacy workspaces, orphan reports and schema/identity mismatches require investigation. They are not deleted or guessed into ownership.
- Recovery-created quarantine markers are cleared only after all known state is successfully reconciled and verified. Existing operator/legacy quarantine markers are not automatically cleared.
- Local cleanup uncertainty blocks new execution. No global Docker prune, stop-all or unrelated workspace removal is used.

The shutdown hook requests interruption and allows bounded cooperative cleanup for ordinary JVM termination. SIGKILL, power loss and an unresponsive process can bypass it; the persisted journal is the fallback. A container's primary sleep timeout is not cleanup and does not replace removal.

## Local commands

```bash
cd /mnt/d/Backend-Failure-Lab
mvn -f worker/pom.xml verify
java -jar worker/target/bfl-worker.jar recover
java -jar worker/target/bfl-worker.jar outbox
java -jar worker/target/bfl-worker.jar report ATTEMPT_UUID
java -jar worker/target/bfl-worker.jar ack ATTEMPT_UUID --sha256 EXACT_REPORT_DIGEST
```

- recover holds the state lock, cleans incomplete attempts and finalizes recoverable reports. It never recompiles source.
- outbox lists verified pending attempt IDs, exact report digests and local report paths. It does not upload anything.
- report reads and verifies one finalized report. Its display sanitizes terminal control characters; file bytes remain unchanged for hashing.
- ack is an explicit local acknowledgement, not proof of remote server acceptance. It requires the exact stored digest, is idempotent, retains immutable report bytes and changes delivery to ACKNOWLEDGED.

The existing run and run-project commands automatically reconcile before new resource creation. Pending reports do not prevent a separate local operator assessment; they remain durable. Remote admission later needs an explicit delivery/ownership policy, not an assumption that local ack means accepted by a server.

## Verification and repeatable checks

```bash
# Build only (compile production and test sources without executing tests):
mvn -f worker/pom.xml -DskipTests package

# Full verification, with approved images already present:
python3 scripts/check.py --live
```

The maintained gate runs unit tests, original Java fixtures, multi-file Spring fixtures and scripts/verify-recovery.py. The recovery suite uses private test state and processes it spawned, covering workspace-only SIGKILL, created-container-before-ID-checkpoint SIGKILL, saved-assessment SIGKILL, actual hello execution SIGKILL, automatic next-run recovery, actual Spring application/probe interruption, ordinary SIGTERM and durable outbox acknowledgement. Unit tests cover corrupt journals/reports, atomic-write remnants, immutable report/ack conflicts, workspace traversal/symlinks and ownership-query failure/mismatch.

These are process-kill and filesystem-checkpoint tests, not a physical power-cut experiment. The fixture helper is in src/test and is not packaged into the production JAR. The script never enables production pause/fault-injection flags and does not rebuild images or use learner databases.

## Operational limits and next integration

- Reports are bounded to 512 KiB; journals and source input have separate bounds. New attempts require at least 16 MiB free on the state filesystem. Count-based retention/archival is not automated: monitor disk use and retain pending reports until a real delivery policy exists.
- State format schema 1 is new. Earlier unjournaled workspaces cannot be safely adopted without inspection; downgrading a worker that has durable state is unsupported.
- No lease token, API secret, remote result endpoint or automatic HTTP receipt handling was added. A future transport must send the exact durable bytes/digest and persist acknowledgement only after validating a matching fenced receipt.
- Losing the complete state disk cannot be repaired from Docker labels alone. Backups, storage relocation and external service ownership are separate operational work.
