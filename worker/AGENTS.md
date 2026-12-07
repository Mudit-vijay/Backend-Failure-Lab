# Worker implementation boundaries

These instructions supplement the root conventions. Read [worker usage](README.md) and [recovery operations](../docs/worker-recovery.md) when changing the corresponding interface.

## Choose the affected boundary

- WorkerMain / WorkerConfig: CLI parsing, operator configuration, output and exit codes.
- LabManifest / LabDefinition / ProjectWorkspace: trusted YAML, pinned base/policy/source identity, allowed replacement paths and bounded UTF-8 snapshots.
- ProjectLabRunner / JavaLabRunner / DockerClient / ProcessRunner: execution profiles, command budgets, pipe handling and owned lifecycle.
- AttemptJournal / DurableFiles / StateCodec / AttemptStore / WorkerRecovery / WorkerState: schema, durable checkpoints, local ownership, reports/outbox and restart reconciliation.
- HttpAssessment / ProjectReport / RunReport and the lab's Probe: trusted observations, attribution, verdicts and bounded diagnostics.

## Invariants

- Persist immutable attempt identity and resource intent before creation; checkpoint the actual container ID afterward. Recovery must handle creation success followed by a lost acknowledgement/checkpoint.
- Hold the state directory's OS lock for ownership-sensitive work. Keep persistent state canonical and private on the Linux filesystem. A lock file's existence is not proof that a process holds its lock.
- Maintain file force, atomic same-directory rename and directory force. Do not substitute ordinary writes or non-atomic replacement while claiming crash durability. Validate schema, types, immutable identity and report digests; preserve evidence on malformed/ambiguous state.
- Match state identity, attempt, component, name and recorded container ID as applicable before removal. Failed inspection is not absence. Delete only the journaled workspace, without following symlinks outside it.
- Reconcile unfinished work before starting another local attempt. Never rerun source merely to recover a report or resolve delivery uncertainty.
- Keep the durable pre-cleanup assessment separate from the final report. Award a final pass only after trusted assessment and confirmed local cleanup. Report bytes/digests are immutable; acknowledgement must match the exact stored report.
- Keep local outbox state separate from HTTP acceptance. New middleware integration must define a versioned authenticated receipt/lease contract rather than repurposing local ack as proof of delivery.
- Preserve recovery quarantine on unresolved local resources; do not automatically adopt legacy/foreign state. Any future remote database cleanup failure must remain separate from local worker health.
- Never pass worker credentials, host control paths or the Docker socket into learner containers. Learners cannot choose commands, images, manifests, build plugins or verdicts through replacements.
- Read existing state/version compatibility before changing persisted schemas, public commands or report contracts. Test old/invalid reads deliberately; do not silently guess a migration or downgrade.

## Verification and handoff

Follow the root's requested verification mode. When runtime tests are deferred, compile and document the pending checks rather than starting Docker. When permitted, use the maintained gate with live ownership/recovery fixtures for these boundaries. A successful intermediate run is not evidence for later source changes.

Explain important lifecycle transitions with one real attempt and one interruption/cleanup failure. Keep implementation status and command details in the existing docs, including any unverified behavior. This worker remains an operator-controlled local profile unless stronger admission/isolation has actually been implemented and verified.
