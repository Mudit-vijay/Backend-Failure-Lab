# Copy-paste handoff for Claude

Upload system-design.md with this prompt, and give Claude repository access or a current source checkout. A local file path alone will not let a separate chat read your machine.

---

I am Mudit Vijay, building Backend Failure Lab (BFL). Please read the attached system-design.md and inspect the current code before making changes.

Repository: https://github.com/Mudit-vijay/Backend-Failure-Lab

The design was reviewed against commit ef45f0d9a2cb81146e9fe18175da955c347161bb. Later commits may differ; verify what actually exists. My contribution focuses on system/database design, and implementation has been developed using OpenAI Codex. I want readable, incremental changes and explanations of the important design decisions and failure paths.

What exists: a Java 21 Linux worker, a one-file Java smoke profile, and a multi-file Spring Boot idempotency lab. Lab-author lab.yaml controls which existing Java business-logic files are editable and their size limits. The worker snapshots a pinned base plus complete replacements, packages the whole project offline in an approved SDK, starts the app, and grades trusted HTTP observations from a separate probe container. It has a local lock, resource limits, verified owned cleanup and quarantine.

What does NOT exist: middleware application, PostgreSQL queue/migrations, React frontend, public learner authentication, durable attempt journals/results/outbox, automatic restart recovery, remote claims/leases, and learner-owned hosted database execution. Do not claim them as implemented because the design describes them.

Architecture: React -> Java middleware -> PostgreSQL, with a Java worker on my own Ubuntu/WSL laptop making outbound claim/renew/result calls to middleware. The browser never connects directly to the worker or Docker. Keep deployment settings configurable for a later Linux VM. No paid service or infrastructure is authorized. Anonymous code execution on my personal laptop is not qualified.

Preserve these boundaries:

- Editable files come from each lab's YAML, not a fixed two-file Java check. Existing published v1 policy still selects two files; verification demonstrates three-file support.
- Learners cannot replace the manifest, POM, dependencies, SDK, launch commands or grader, and cannot upload arbitrary projects/paths.
- Pin base/configuration/source identities and the approved SDK per attempt. Build the assembled project; do not assume changed files execute independently.
- Keep assessment separate from learner stdout. A successful process exit or missing tests must never award completion.
- Delete only verified owned containers/workspaces. A failed Docker query is not proof of absence. Preserve diagnostics/quarantine on uncertain local cleanup.
- Future middleware must use immutable submissions, owner-scoped reads, idempotent same-key retries, atomic claims, expiring leases, fenced reports, a sweeper and atomic completion. Proposed database/API sections are not existing code.
- Future result delivery needs durable bytes/digests and receipt reconciliation, not recompilation after a lost acknowledgement.
- Hosted database labs should support hosted PostgreSQL providers first. Keep future remote DB cleanup warnings separate from local worker quarantine.
- Never place real secrets, personal documents, build artifacts or SDK caches in the public repository. Do not publish, push, deploy or provision services unless I request it for that task.

Important worker classes: WorkerMain, WorkerConfig, LabManifest, LabDefinition, WorkerState, ProjectWorkspace, ProjectLabRunner, DockerClient, ProcessRunner, HttpAssessment, ProjectReport, JavaLabRunner and RunReport. The separate trusted transport is labs/spring-idempotency/v1/sdk/Probe.java.

Run the maintained gate inside Ubuntu: python3 scripts/check.py. Run --live as well for execution, ownership, recovery or integration changes once its approved Docker images exist. The recorded baseline passed 40 unit tests plus six Java and nine project live scenarios; do not treat those counts as a permanent target or mocks as live integration. Update meaningful tests and documentation for the requested behavior, and state any unverified part honestly.

For your first reply, identify what my requested task affects, any conflict with the attached design, and the smallest observable acceptance criteria. Then proceed within the scope I authorize; ask only for genuinely missing information. Do not generate the entire remaining platform without review.

My next task is:

[Replace this line with the specific feature, bug or explanation I want.]

---

The next recommended implementation is durable worker state and crash recovery before remote queue admission. If I request another area, explain dependencies and keep the request bounded.
