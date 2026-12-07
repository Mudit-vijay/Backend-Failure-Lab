# BFL working conventions

## Scope and architecture

- Inspect the current code and nearest scoped AGENTS.md before changing a component. Preserve user edits and make the smallest coherent change that satisfies the request.
- Treat [README](README.md) and the affected component documentation as implementation context. [System design](docs/system-design.md) separates working features from proposed APIs/database tables; a diagram or planning README does not establish implementation.
- Preserve the three-service boundary: React presents/submits; Java middleware owns admission, queue/ownership and accepted results; the Linux worker executes fixed lab profiles. The browser must not control Docker or receive worker credentials.
- The worker initially runs on the owner's laptop. Keep machine-specific paths, addresses and approved images configurable for later Linux deployment. Respect zero-new-service-cost constraints; do not provision paid resources.
- Continue authorized reversible work without unnecessary confirmation. Commit, push, publish or deploy only when the current request authorizes it; an earlier publication does not authorize every later change.

## Implementation and explanation

- Prefer descriptive names, small methods and explicit conditionals. Reuse established dependencies/conventions; add abstractions only for a concrete requirement.
- Keep source identity, lab policy and grading separate. Editable business-logic files come from each lab's validated YAML; do not hardcode today's filenames or file count in the worker.
- Define observable acceptance criteria, update meaningful tests for changed behavior/failure paths, and update affected documentation together. Do not write tests that only mirror wording or require a fixed test total.
- For explanations, define unfamiliar command/Java/OS terms before using them. Follow a real input through argument positions, variable values, branches, side effects, output and one relevant failure. Distinguish displaying a result from executing the action that produced it.
- Keep changing status, machine details and investigation notes in the relevant docs/reports, not in growing instruction files. Do not describe local-only behavior as deployed or runtime-verified behavior as proven by compilation.

## Verification modes

Honor the user's latest execution constraint. An instruction to build first and defer tests remains in effect until the user permits testing; instruction/documentation edits do not lift it.

- Documentation/instruction-only: validate links, skill metadata and whitespace; no application execution or Docker startup is needed.
- Build-only: from Ubuntu at the repository root, use `mvn -f worker/pom.xml -DskipTests package`. This compiles production/test sources and packages the JAR; it does not verify behavior.
- Normal code verification, when permitted: `python3 scripts/check.py` from the repository root in Ubuntu. This is the maintained entry point; extend it rather than creating a competing gate.
- Runtime verification, when permitted and relevant: add `--live` for container lifecycle, ownership, execution profiles, interruption/recovery or worker integration changes. It needs approved existing images. Do not rebuild images or operate on real learner databases merely to obtain a green gate.
- Add `--offline` only if the required Maven artifacts are cached. A missing prerequisite is INCOMPLETE, not PASS. Never reuse stale reports, silently skip failures or treat mocks as real integration.

Report implementation, build evidence, tests actually run and material pending verification separately. Keep outbox acknowledgement distinct from real remote delivery and process-kill tests distinct from physical power-cut experiments.

## Repository hygiene

- Keep credentials, private keys, personal documents, build output, SDK downloads, journals, outbox reports and temporary learner workspaces outside tracked source. Preserve ignore rules and LF text normalization.
- Never erase recovery evidence or quarantine markers just to unblock a test. Scope mutations to verified owned resources; no global Docker stop/prune cleanup.
- Do not introduce additional cloud tools, public exposure or data uploads simply because they are available.

## Reusable skills

Use only the skill relevant to the task; do not load every skill for a small change.

- [BFL development](.agents/skills/bfl-development/SKILL.md): implementation, debugging and review across component boundaries.
- [Worker development](.agents/skills/bfl-worker-development/SKILL.md): execution, YAML assembly, durable state, cleanup and recovery.
- [Code explanation](.agents/skills/bfl-code-explanation/SKILL.md): beginner-friendly walkthroughs of commands, Java and system behavior.
