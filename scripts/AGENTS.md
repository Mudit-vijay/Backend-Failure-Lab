# Development and verification scripts

- scripts/check.py is the maintained gate. Integrate targeted verification helpers there when executable behavior needs new coverage; do not create an independent competing acceptance command.
- Keep build, controlled/unit verification and actual live integration evidence distinct. Inspect exit codes, fresh reports and expected outcomes; do not accept old reports or swallow failures.
- Respect the user's execution mode. Build-only must not start Docker, execute submitted applications, download/build SDKs or run crash fixtures as a hidden side effect.
- Verification uses private temporary state, newly spawned process IDs and exact resource ownership. Kill only spawned fixture processes. Remove only verified owned resources; preserve failure evidence instead of global cleanup.
- Preserve unrelated containers and databases. A changed inventory may be caused by concurrent external work: report uncertainty and inspect rather than deleting unknown resources to restore a baseline.
- Bound subprocess time/output. A failed SDK/prerequisite check is not a learner compilation failure. Runtime reports must identify what actually ran and which source/configuration identities were checked.
- SDK setup delegates YAML validation to the packaged worker. Do not introduce a divergent Python parser, hardcoded editable-file list or silent manifest/hash refresh.
- Keep generated reports, temporary files and tool archives ignored. Write evolving evidence and limitations to the affected documentation; instruction edits require only appropriate static validation.
