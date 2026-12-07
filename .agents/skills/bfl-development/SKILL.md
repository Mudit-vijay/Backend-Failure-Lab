---
name: bfl-development
description: Implement, debug or review Backend Failure Lab changes across its worker, lab definitions and planned service boundaries. Use for BFL repository development; explanation-only requests belong to bfl-code-explanation.
---

# BFL development

Read the root/scoped AGENTS.md and affected source before choosing an approach. Consult [current scope](../../../README.md) and only the relevant part of [system design](../../../docs/system-design.md). The design contains proposed service/database/API behavior: inspect actual files before claiming it exists.

Identify the requested observable behavior and component owner. Preserve the browser/middleware/worker separation, laptop-first execution and spending constraints. Implement the smallest complete increment; preserve unrelated user edits. Do not build the entire proposed platform when one boundary is requested.

For changes crossing components, define their versioned payload, identity, failure and authorization semantics before changing both ends. For future PostgreSQL work, use real transaction/constraint verification rather than claiming a mock establishes queue correctness. For future frontend work, source completion from accepted server records and keep immutable retry input distinct from editable drafts.

Add meaningful acceptance/regression coverage and update existing docs with behavior changes. Follow the root's requested verification mode: build-only means no tests/containers; normal verification uses the maintained gate; affected runtime boundaries need live verification when permitted. Do not count skipped or stale evidence as success.

Report the outcome, relevant files, how to use it and material limitations. Keep implementation, compilation, controlled tests and real integration evidence separate. Publication/deployment requires task authorization; development work alone is not permission to push.
