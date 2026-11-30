# YAML lab configuration

Configuration is written by the platform/lab author. Learner changes never include or replace lab.yaml. Every file on the editable list must already exist in the pinned base under src/main/java and end in .java. Changes remain whole-file replacements; deletion, rename and new-file upload are not implemented.

```yaml
schemaVersion: 1
labVersionId: spring-idempotency-v1
assessment: spring-idempotency
baseSha256: ed09fca0ca28d59ae2ed9e0b64b9efea04b1d52e44a74a4892163841477caf92
editableFiles:
  - src/main/java/bfl/lab/OrderService.java
  - src/main/java/bfl/lab/IdempotencyStore.java
limits:
  maxFileBytes: 65536
  maxSubmissionBytes: 131072
```

The base hash above belongs to the shipped sample only. Do not copy it for an unrelated base. It is the SHA-256 of sorted project-relative names, NUL, each file's UTF-8 SHA-256, and newline, using the existing LabDefinition fingerprint algorithm.

## Choose editable business logic

Add the existing service, policy, validator or domain-source paths needed for that exercise. There is no two-file engine limit. POM/resources/build scripts/SDK/grading paths are outside the permitted source prefix and remain protected. A listed controller can be edited if that lab needs it, but the external contract tested by the selected grader must still hold.

The published sample retains its two-file policy. The live suite demonstrates a temporary three-file variant: StoredRequest.java gains a matches method, OrderService calls it, and IdempotencyStore is also replaced. This proves actual compilation across three changed files without changing the shipped lab's policy.

For a new published editable surface, use a new labVersionId and matching SDK lab label. A new assessment name also requires a trusted grader implementation; today only spring-idempotency is supported. Do not imply that writing inventory or another name in YAML creates a new test suite.

## Limits and validation

- Manifest: at most 16 KiB, one YAML document, schema version 1, exact required fields.
- Duplicate mapping keys/list paths, arbitrary object tags, collection aliases, excessive nesting, unknown fields and wrong field types are rejected.
- 1–64 editable existing Java paths; absolute paths, traversal, empty segments and backslashes are rejected.
- maxFileBytes: positive integer up to 1,048,576 bytes.
- maxSubmissionBytes: positive integer up to 4,194,304 bytes and at least maxFileBytes.
- Both filesystem snapshot reads and in-memory assembly enforce configured UTF-8 byte limits. Lower limits are enforced, and larger approved limits do not retain the previous 64 KiB replacement cap.
- Fixed base snapshot size/entry/depth limits and container CPU/memory/time caps remain system-owned. YAML cannot loosen these or choose commands, images or credentials.

## Inspect without execution

```bash
mvn -f worker/pom.xml verify
java -jar worker/target/bfl-worker.jar lab-info --lab-root labs/spring-idempotency/v1
python3 scripts/build-project-sdk.py --validate-only
```

lab-info prints validated key=value metadata and the exact configuration fingerprint. It does not call Docker or create worker state. The SDK builder uses that same Java parser, avoiding a separate Python YAML dependency or divergent validation rules.

Project reports contain base, configuration and assembled source fingerprints. Formatting/comment changes alter the exact YAML fingerprint; the base and source digests remain content-based. The future middleware must preserve these identities for each job. No remote YAML upload, queue, or durable job persistence is implemented by this configuration change.
