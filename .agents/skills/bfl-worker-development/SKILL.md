---
name: bfl-worker-development
description: Implement, debug or review BFL Java worker execution, safe project assembly, durable journals, report outbox, cleanup and recovery. Use when changing these worker boundaries rather than unrelated frontend work.
---

# BFL worker development

Read root and worker-scoped AGENTS.md. Establish current behavior from the affected source, not historical milestone notes. Load only references relevant to the change:

- [Worker usage](../../../worker/README.md): supported CLI and configuration.
- [Recovery](../../../docs/worker-recovery.md): state layout, checkpoints, report/outbox semantics and verification limitations.
- [YAML policy](../../../docs/lab-configuration.md): lab-author editing/limit contract and fingerprints.
- The selected lab README: base/SDK and behavioral assessment contract.

Locate the transition affected by the request: validation, source snapshot, resource intent/create, build/start/observe, assessment save, cleanup, final report, acknowledgement or restart reconciliation. Preserve immutable identity, local lock ownership, bounded execution and the separation between learner behavior and trusted verdicts.

For recovery changes, trace the crash windows before and after each durable write and external operation. Define which last committed checkpoint remains authoritative, how resources are proved owned and how uncertain delivery is resolved without rerunning source. Validate incompatible/corrupt state instead of silently deleting or migrating it. Local ack is not an authenticated remote receipt.

Choose verification under the current user constraint. If build-only is requested, compile production/test sources and explicitly leave runtime verification pending. Otherwise use the maintained gate, including relevant live fixtures for lifecycle/recovery work once approved images are available. Never rebuild images, mutate learner databases or clear real quarantine merely to satisfy the gate.

Update interface/state documentation alongside the implementation. Describe ordinary interruption, forced process kill and power/storage loss with their actual evidence limits; do not claim physical power-cut safety from a process fixture or compilation.
