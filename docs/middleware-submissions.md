# Middleware submission system design

Implemented increment, 7 December 2026. This is admission and immutable queue storage; execution ownership and accepted results remain planned.

```mermaid
sequenceDiagram
    participant Client as Authenticated local operator
    participant API as JobController
    participant Service as JobService
    participant DB as PostgreSQL
    Client->>API: POST /v1/jobs + Idempotency-Key + files
    API->>Service: Authenticated owner, key, immutable input
    Service->>DB: Read published policy and validate files
    Service->>DB: BEGIN READ COMMITTED, lock admission row
    Service->>DB: Expire stale queue, find owner/key
    alt Same key and matching input
        DB-->>Service: Existing job
        Service-->>Client: 200, same job ID/current status
    else Same key, different input
        Service-->>Client: 409 conflict, no overwrite
    else New key and room
        Service->>DB: Insert job and all replacements; COMMIT
        Service-->>Client: 201, new job ID
    else Full queue
        Service-->>Client: 429, key remains available for retry
    end
```

```mermaid
erDiagram
    USERS ||--o{ JOBS : owns
    LAB_VERSIONS ||--o{ LAB_FILES : registers
    LAB_VERSIONS ||--o{ JOBS : pins
    JOBS ||--o{ JOB_FILES : snapshots
    USERS {
        uuid id PK
    }
    LAB_VERSIONS {
        text id PK
        text base_sha256
        text configuration_sha256
        text assessment_profile
        int max_file_bytes
        int max_submission_bytes
    }
    LAB_FILES {
        text lab_version_id PK,FK
        text relative_path PK
        text base_sha256
        boolean editable
    }
    JOBS {
        uuid id PK
        uuid owner_id FK
        uuid idempotency_key
        text lab_version_id FK
        text submission_fingerprint
        text expected_source_sha256
        text status
        timestamptz created_at
        timestamptz expires_at
    }
    JOB_FILES {
        uuid job_id PK,FK
        text relative_path PK
        text replacement_content
        text content_sha256
    }
    ADMISSION_LOCK {
        int id PK
    }
```

UNIQUE(jobs.owner_id, jobs.idempotency_key) is the idempotency constraint. The singleton ADMISSION_LOCK row serializes the short admission/capacity section across instances. It is not a learner/job junction table or an execution lock. The user, job and replacement inserts commit together; failed file storage must not leave a queued shell job or consumed key.

Important code to study:

1. JobService.submit: policy validation, transaction, database lock, replay/conflict, quota and atomic writes.
2. SubmissionIdentity: versioned request identity versus the worker-compatible assembled source fingerprint.
3. V1__submission_queue.sql: unique/foreign-key constraints, queue indexes and immutable snapshot guards.
4. JobController / LocalOperatorSecurity: trusted principal, HTTP contract, status codes and owner-scoped reads.
5. SubmissionPostgresIT / verify-middleware.py: concurrent retries, rollback, independent instances and temporary database ownership.

The retry guarantee is one admitted job per owner/key. It does not claim exactly-once execution. Expiry keeps queued work from waiting forever while the laptop is offline; it never invents a completion. Retained idempotency records are not yet automatically purged.

Before connecting the worker, add authenticated compatible claims, fenced attempts/leases with database time, bounded renewals, stale-lease expiry, immutable result/receipt acceptance and completion transactions. The worker's local acknowledgement remains different from remote acceptance. Add public admission, retention and frontend integration separately. API paths live in middleware ApiRoutes.java; a future worker adapter must use its own single configurable base URL and centralized path definitions matching this versioned contract.

The [middleware README](../middleware/README.md) specifies exact requests, limits, local setup and verification commands. The [overall system design](system-design.md) continues to distinguish later target behavior.
