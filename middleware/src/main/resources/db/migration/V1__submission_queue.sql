CREATE TABLE users (
    id uuid PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE lab_versions (
    id text PRIMARY KEY,
    base_sha256 text NOT NULL CHECK (base_sha256 ~ '^[a-f0-9]{64}$'),
    configuration_sha256 text NOT NULL CHECK (configuration_sha256 ~ '^[a-f0-9]{64}$'),
    assessment_profile text NOT NULL,
    max_file_bytes integer NOT NULL CHECK (max_file_bytes BETWEEN 1 AND 1048576),
    max_submission_bytes integer NOT NULL CHECK (max_submission_bytes BETWEEN 1 AND 4194304)
);
CREATE TABLE lab_files (
    lab_version_id text NOT NULL REFERENCES lab_versions(id),
    relative_path text NOT NULL,
    base_sha256 text NOT NULL CHECK (base_sha256 ~ '^[a-f0-9]{64}$'),
    editable boolean NOT NULL,
    PRIMARY KEY (lab_version_id, relative_path)
);
CREATE TABLE admission_lock (id integer PRIMARY KEY CHECK (id = 1));
INSERT INTO admission_lock VALUES (1);

CREATE TABLE jobs (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id),
    lab_version_id text NOT NULL REFERENCES lab_versions(id),
    idempotency_key uuid NOT NULL,
    submission_fingerprint text NOT NULL CHECK (submission_fingerprint ~ '^[a-f0-9]{64}$'),
    expected_source_sha256 text NOT NULL CHECK (expected_source_sha256 ~ '^[a-f0-9]{64}$'),
    status text NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED', 'EXPIRED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL,
    CONSTRAINT owner_idempotency_unique UNIQUE (owner_id, idempotency_key)
);
CREATE INDEX jobs_queue ON jobs(created_at, id) WHERE status = 'QUEUED';
CREATE INDEX jobs_expiry ON jobs(expires_at) WHERE status = 'QUEUED';
CREATE TABLE job_files (
    job_id uuid NOT NULL REFERENCES jobs(id),
    relative_path text NOT NULL,
    replacement_content text NOT NULL,
    content_sha256 text NOT NULL CHECK (content_sha256 ~ '^[a-f0-9]{64}$'),
    PRIMARY KEY (job_id, relative_path)
);

-- Immutable request snapshots and catalog rows. Status transitions remain updateable.
CREATE FUNCTION guard_job_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id, NEW.owner_id, NEW.lab_version_id, NEW.idempotency_key,
           NEW.submission_fingerprint, NEW.expected_source_sha256, NEW.created_at, NEW.expires_at)
       IS DISTINCT FROM ROW(OLD.id, OLD.owner_id, OLD.lab_version_id, OLD.idempotency_key,
           OLD.submission_fingerprint, OLD.expected_source_sha256, OLD.created_at, OLD.expires_at) THEN
        RAISE EXCEPTION 'immutable job snapshot';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER immutable_job BEFORE UPDATE ON jobs FOR EACH ROW EXECUTE FUNCTION guard_job_snapshot();
CREATE FUNCTION reject_snapshot_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'immutable snapshot'; END $$;
CREATE TRIGGER immutable_files BEFORE UPDATE ON job_files FOR EACH ROW EXECUTE FUNCTION reject_snapshot_update();
CREATE TRIGGER immutable_lab BEFORE UPDATE OR DELETE ON lab_versions FOR EACH ROW EXECUTE FUNCTION reject_snapshot_update();
CREATE TRIGGER immutable_lab_files BEFORE UPDATE OR DELETE ON lab_files FOR EACH ROW EXECUTE FUNCTION reject_snapshot_update();
