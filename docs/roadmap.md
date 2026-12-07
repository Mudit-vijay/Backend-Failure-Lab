# Rebuild plan — target 2 December 2026

This is a target for a local portfolio demonstration, not a promise of anonymous public hosting.

| Part | Intended date | Acceptance |
|---|---|---|
| 1. Local Java execution foundation | 27 November | Build, meaningful unit tests, and real passing/failing/compile-error/timeout fixtures; owned resources removed |
| 2. Local multi-file Spring Boot execution | 28 November | Pinned base, allowlisted replacement files, clean offline build, startup/readiness, separate trusted behavioral harness and owned cleanup; no arbitrary project upload |
| 3. Durable execution and recovery | 29 November | Save attempt identity/result, recover after interruption, quarantine only on uncertain local cleanup; preserve multi-file lab identity |
| 4. Middleware and PostgreSQL | 30 November | Immutable submissions, authenticated roles, idempotent retry, atomic claims, leases, expiry and fenced reports |
| 5. React browser workspace and integration | 1 December | Published starter and editable paths, submit/retry, polling, diagnostics, server-owned completion and real worker integration |
| 6. Acceptance and GitHub preparation | 2 December | Clean setup, end-to-end evidence, secret/personal-file review, demo and accurate limitations |

Keep increments reviewable. Do not recreate the previous entire implementation in one opaque code drop. Finish a part against observed acceptance criteria, not against a calendar label. If a milestone fails, diagnose it and adjust the remaining scope openly.

Learn the execution foundation first: JavaLabRunner (lifecycle), ProcessRunner (bounded commands/output), then DockerClient (isolation/ownership). For multi-file execution, follow LabDefinition, ProjectWorkspace, ProjectLabRunner and HttpAssessment. Each walkthrough should trace one successful example and one failure without requiring memorization of every line.

Actual progress as of 30 November: local multi-file implementation is present. The dates above are the original target sequence, not evidence that milestones were delivered on those dates. Durable recovery, middleware and React remain outstanding; the 2 December scope must be reassessed against their remaining work.

6 December update: durable journals/intents, assessment/report outbox and restart reconciliation are implemented locally. After the initial build-first deferral, the operator authorized verification. The full maintained gate passed: 56 unit tests, six Java scenarios, nine project scenarios and eight recovery/outbox scenarios. Physical power-cut behavior remains untested. Middleware and React remain outstanding.

7 December update: middleware submission admission is implemented and verified with three unit tests and twelve real PostgreSQL/HTTP integration tests. Same-owner/key retries, conflicting reuse, immutable job/file storage, concurrent capacity, owner-scoped reads, queued expiry and independent-instance replay are covered. Worker claims/leases/results/completion, public authentication and React remain outstanding. See [submission design](middleware-submissions.md).
