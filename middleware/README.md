# Middleware — submission admission increment

Java 21 / Spring Boot 4.1.3, JDBC, PostgreSQL and Flyway. This service stores immutable submissions and a bounded database-backed queue. It does not execute learner code. Worker claims, leases, result acceptance, completion, public authentication and React integration are future increments.

## Implemented API

Routes are centralized in [ApiRoutes.java](src/main/java/io/github/muditvijay/bfl/middleware/ApiRoutes.java).

| Method/path | Behavior |
|---|---|
| GET /v1/labs | Registered version IDs, base/configuration hashes, assessment and byte limits |
| POST /v1/jobs | Validate and atomically save a job and its file replacements |
| GET /v1/jobs/{id} | Authenticated owner's status and immutable identity; another owner's ID returns 404 |

POST requires `Content-Type: application/json` and `Idempotency-Key: UUID`:

```json
{
  "labVersionId": "spring-idempotency-v1",
  "configurationSha256": "4f7bf4d9bef94a6aa8a60e3219d3a1ae5be6b7cfd02b93566088745106084a3c",
  "files": [
    {"path": "src/main/java/bfl/lab/OrderService.java", "content": "complete replacement Java source"}
  ]
}
```

An empty files list submits the starter. Each supplied content is the complete replacement file, not a line diff. The published lab permits OrderService.java and IdempotencyStore.java under src/main/java/bfl/lab/. The version/configuration identity and database allowlist control this policy; requests cannot choose build commands or editable paths.

| Situation | HTTP result |
|---|---|
| New owner/key and valid input with queue room | 201 + new job; Location header points to status |
| Same authenticated owner/key and identical canonical input | 200 + original job, including its current status |
| Same owner/key with different valid input | 409 IDEMPOTENCY_CONFLICT |
| New key with identical code | New job, subject to queue capacity |
| Invalid/missing UUID header, unknown lab/configuration, protected/duplicate path, invalid Unicode/NUL, byte overflow | 400; key is not consumed |
| JSON body exceeds 2 MiB, including chunked transfer | 413 |
| Encoded/compressed request body | 415 |
| Queue full for a new key | 429; identical existing-key replays still work |
| Database failure | 503; retry exactly the same input/key |

The browser creates one UUID for each intentional submission and keeps its exact immutable payload for network retries. A deliberate new Run uses a new key. The server derives owner identity from authentication, never a userId supplied in JSON. Source order in files does not affect request identity; whitespace, line endings, content, paths and lab configuration do.

## Transaction and tables

Flyway V1 creates users, lab_versions, lab_files, jobs, job_files and a single admission_lock row. V2 registers the current published worker lab using exact checked-in manifest/base-file hashes. These are control-plane tables, separate from any future learner database.

1. Validate the registered lab and approved replacements; calculate request and assembled-source fingerprints.
2. Inside a READ COMMITTED transaction, lock admission_lock row 1. This serializes the small pilot's admission across service instances.
3. Expire stale queued jobs using database time, then look up (owner_id, idempotency_key).
4. Return an identical existing job or reject conflicting key reuse. Do this before checking capacity.
5. For new keys, check global capacity, insert user if needed, job and every replacement in the same transaction.
6. Commit before replying. A failed file insert rolls back the job and key too. UNIQUE(owner_id, idempotency_key) provides database enforcement in addition to the admission protocol.

Job snapshots and file updates are protected by database triggers. No update/delete submission API exists. Current statuses are QUEUED and EXPIRED; subsequent execution states require a new migration and claim contract. The queue defaults to 10 active jobs with a 900-second TTL. A 15-second scheduled sweep and lazy submit/status checks expire queued jobs even when the worker is offline. An expired job/key is retained; retrying it returns EXPIRED, while a deliberate new run needs a new key.

The admission mutex is intentionally short and contains no execution/network calls. It is a small-pilot throughput tradeoff, not a high-volume queue design. Other writers must use this admission protocol. Completed/expired identity retention is not automated; capacity bounds active jobs, not total historical storage. Public rate limits, retention and worker assignment are separate work.

Request fingerprint v1: SHA-256 of UTF-8 fields prefixed with a four-byte big-endian byte length: bfl-submission-v1, lab ID, configuration SHA-256; then four-byte file count; then each sorted path and lowercase SHA-256(content UTF-8) as length-prefixed fields. The key and owner scope lookup, not content identity. The assembled hash matches the worker: sorted full-base paths + NUL + content hash + newline, SHA-256 over that UTF-8 sequence, replacing registered base digests only for approved edits. These hashes serve different purposes.

## Local operation

Bind defaults to 127.0.0.1. Configure an existing dedicated local PostgreSQL database and credentials in environment variables (never commit them):

```bash
cd /mnt/d/Backend-Failure-Lab
export BFL_DB_URL='jdbc:postgresql://127.0.0.1:5432/bfl_control'
export BFL_DB_USER='your_local_database_user'
read -rsp 'Database password: ' BFL_DB_PASSWORD; echo
export BFL_DB_PASSWORD
export BFL_OPERATOR_ID="$(cat /proc/sys/kernel/random/uuid)"
read -rsp 'Operator password (24-72 UTF-8 bytes): ' BFL_OPERATOR_PASSWORD; echo
export BFL_OPERATOR_PASSWORD
mvn -f middleware/pom.xml package
java -jar middleware/target/bfl-middleware.jar
```

Flyway migrates the explicitly configured database; no default remote database or stored credentials exist. Keep BFL_OPERATOR_ID stable between restarts to preserve ownership. HTTP Basic username is that UUID, password is the configured operator password; only this local operator is admitted. The password is BCrypt encoded in memory, not persisted in users. Public signup/OAuth, invites, HTTPS deployment and browser authentication are not implemented. Do not treat this loopback operator setup as a public deployment.

For an authenticated metadata request, curl prompts for the operator password:

```bash
curl --user "$BFL_OPERATOR_ID" http://127.0.0.1:8080/v1/labs
```

Optional configuration: BFL_HTTP_ADDRESS, BFL_HTTP_PORT, BFL_QUEUE_CAPACITY (1-1000), BFL_QUEUE_TTL_SECONDS (1-86400). No machine-specific path is embedded. A deployment needs deliberate migration/runtime database privileges; the temporary verification database is not a production role model.

## Verification

```bash
# Maintained gate: worker + middleware build/unit checks, no Docker required.
python3 scripts/check.py

# Add real PostgreSQL/HTTP admission checks, without repeating worker live execution.
python3 scripts/check.py --middleware-live

# All worker and middleware live checks.
python3 scripts/check.py --live
```

Add --offline only with cached dependencies. PostgreSQL verification uses the existing postgres:17-alpine image, creates a uniquely labeled temporary local container on a random loopback port, runs Flyway and actual JDBC/HTTP tests, then verifies owned cleanup and unchanged other-container inventory. No learner database or paid service is used. Missing prerequisites fail the gate. Direct postgres-it tests require the helper's explicitly guarded temporary database environment; they never fall back to an application database.

See [submission design](../docs/middleware-submissions.md), [verification](../docs/verification.md), and the broader [system design](../docs/system-design.md). PostgreSQL [unique constraints](https://www.postgresql.org/docs/17/ddl-constraints.html#DDL-CONSTRAINTS-UNIQUE-CONSTRAINTS) and Spring [transaction boundaries](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/annotations.html) document the underlying mechanisms.
