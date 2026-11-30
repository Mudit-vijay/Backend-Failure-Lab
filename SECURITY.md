# Execution scope and secret handling

Backend Failure Lab is currently a local, operator-controlled portfolio demonstration. The implemented worker supports a Java smoke lab and one fixed multi-file Spring Boot idempotency lab. Middleware, public learner authentication, hosted database labs and durable crash recovery are not implemented.

Do not expose the worker or accept anonymous submissions on a personal laptop. Docker resource/network restrictions reduce access but are not a qualification for hostile multi-tenant execution. The worker has Docker control privileges; submitted applications and the separate assessment probe do not receive its socket or credentials.

Only platform authors control lab.yaml, the pinned base, SDK images, build commands and grading. Learner inputs are bounded replacements for allowlisted Java source files. Test/reference source is public; assessment integrity does not depend on its secrecy.

Keep real credentials, private keys, environment files, worker state, IDE state, build output and diagnostic artifacts out of Git. Ignore rules are preventative and do not remove a secret already committed. If a real secret enters repository history, revoke/rotate it and address the history before publishing.

Report reproducible non-sensitive bugs through repository issues. Do not include real tokens, personal data or learner submissions in public reports. No live credentials are required to build or run the supplied local labs.
