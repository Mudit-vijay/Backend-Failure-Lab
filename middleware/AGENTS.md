# Middleware boundaries

Read the root conventions, middleware README and affected API/migration before editing. Keep the current operator-only admission service distinct from planned worker claims, leases and public authentication.

- Derive owner identity from the authenticated principal; never accept a body/header user ID as authority. Scope job reads by owner.
- Preserve versioned canonical input identity, published lab policy, byte limits and exact source text. Keep request fingerprint separate from assembled source hash and worker result digest.
- Same owner/key plus same canonical request returns the existing job; conflicting reuse cannot overwrite it. Persist job and all replacement files in one PostgreSQL transaction. In-memory maps/check-then-insert alone cannot enforce admission across processes.
- Preserve database unique constraints and the short cross-instance admission lock/capacity protocol. Replays must work when the queue is full or a job is expired. Never hold admission transactions during execution or remote calls.
- Add new Flyway migrations after published schema changes; do not silently edit deployed checksums, lab identities or seed policies. The control-plane database is separate from learner practice databases.
- Verify transaction, concurrency, rollback, ownership and expiry with real isolated PostgreSQL through scripts/check.py --middleware-live. Unit mocks/H2 are not evidence of PostgreSQL correctness. Never target a learner or application database from destructive fixtures.
- Keep local configuration secrets out of source/logs. Do not expose this loopback operator service publicly or provision paid resources as a development side effect.
- Update the implemented API contract and remaining-work boundaries together. Add worker transport only after a fenced claim/lease/result-receipt contract is implemented and tested.
