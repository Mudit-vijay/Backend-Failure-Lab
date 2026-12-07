package io.github.muditvijay.bfl.middleware;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JobService {
    private final JdbcTemplate db;
    private final int capacity;
    private final int ttl;
    public JobService(JdbcTemplate db, @Value("${bfl.queue-capacity:10}") int capacity,
                      @Value("${bfl.queue-ttl-seconds:900}") int ttl) {
        if (capacity < 1 || capacity > 1000 || ttl < 1 || ttl > 86400) throw new IllegalArgumentException("Invalid queue bounds");
        this.db = db; this.capacity = capacity; this.ttl = ttl;
    }

    public record Accepted(JobView job, boolean created) { }
    private record Lab(String id, String configurationHash, int maxFile, int maxTotal) { }
    private static final RowMapper<JobView> JOB = (rs, row) -> new JobView(rs.getObject("id", UUID.class),
            rs.getString("lab_version_id"), rs.getString("status"), rs.getString("submission_fingerprint"),
            rs.getString("expected_source_sha256"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant());

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 15)
    public Accepted submit(UUID owner, UUID key, Submission request) {
        if (request == null || request.labVersionId() == null || request.labVersionId().length() > 100
                || request.configurationSha256() == null || !request.configurationSha256().matches("[a-f0-9]{64}")
                || request.files() == null || request.files().size() > 64) throw ApiException.invalid("Invalid lab identity or files list");
        var labs = db.query("SELECT * FROM lab_versions WHERE id = ?", (rs, row) -> new Lab(rs.getString("id"),
                rs.getString("configuration_sha256"), rs.getInt("max_file_bytes"), rs.getInt("max_submission_bytes")), request.labVersionId());
        if (labs.isEmpty()) throw ApiException.invalid("Unknown published lab version");
        Lab lab = labs.getFirst();
        if (!lab.configurationHash().equals(request.configurationSha256())) throw ApiException.invalid("Lab configuration changed; reload its policy");
        var base = new TreeMap<String, String>();
        var editable = new java.util.HashSet<String>();
        db.query("SELECT relative_path, base_sha256, editable FROM lab_files WHERE lab_version_id = ?", rs -> {
            String path = rs.getString("relative_path"); base.put(path, rs.getString("base_sha256"));
            if (rs.getBoolean("editable")) editable.add(path);
        }, lab.id());
        var files = new TreeMap<String, String>();
        int total = 0;
        for (var file : request.files()) {
            if (file == null || file.path() == null || !editable.contains(file.path())) throw ApiException.invalid("File is not editable in this lab");
            byte[] bytes = SubmissionIdentity.utf8(file.content());
            if (bytes.length > lab.maxFile() || (total += bytes.length) > lab.maxTotal()) throw ApiException.invalid("Replacement byte limit exceeded");
            if (files.putIfAbsent(file.path(), file.content()) != null) throw ApiException.invalid("Duplicate file path");
            base.put(file.path(), SubmissionIdentity.sha256(bytes));
        }
        String fingerprint = SubmissionIdentity.request(lab.id(), lab.configurationHash(), files);
        String expectedSource = SubmissionIdentity.assembled(base);

        // Small-pilot admission mutex is in PostgreSQL, so this works across JVMs too.
        // Never hold it while compiling/running anything. The unique constraint is the final backstop.
        db.queryForObject("SELECT id FROM admission_lock WHERE id = 1 FOR UPDATE", Integer.class);
        expireQueued();
        var previous = db.query("SELECT * FROM jobs WHERE owner_id = ? AND idempotency_key = ?", JOB, owner, key);
        if (!previous.isEmpty()) {
            JobView existing = previous.getFirst();
            if (!existing.submissionFingerprint().equals(fingerprint)) throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "This key already identifies a different submission");
            return new Accepted(existing, false);
        }
        if (db.queryForObject("SELECT count(*) FROM jobs WHERE status = 'QUEUED'", Long.class) >= capacity)
            throw new ApiException(429, "QUEUE_FULL", "Queue is full; retry this submission with the same key later");
        db.update("INSERT INTO users(id) VALUES (?) ON CONFLICT DO NOTHING", owner);
        UUID jobId = UUID.randomUUID();
        db.update("""
                INSERT INTO jobs(id, owner_id, lab_version_id, idempotency_key, submission_fingerprint,
                                 expected_source_sha256, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, clock_timestamp() + (? * interval '1 second'))
                """, jobId, owner, lab.id(), key, fingerprint, expectedSource, ttl);
        for (var entry : files.entrySet()) {
            db.update("INSERT INTO job_files(job_id, relative_path, replacement_content, content_sha256) VALUES (?, ?, ?, ?)",
                    jobId, entry.getKey(), entry.getValue(), SubmissionIdentity.sha256(SubmissionIdentity.utf8(entry.getValue())));
        }
        return new Accepted(db.queryForObject("SELECT * FROM jobs WHERE id = ?", JOB, jobId), true);
    }

    public JobView get(UUID owner, UUID id) {
        expireQueued();
        var jobs = db.query("SELECT * FROM jobs WHERE id = ? AND owner_id = ?", JOB, id, owner);
        if (jobs.isEmpty()) throw new ApiException(404, "JOB_NOT_FOUND", "Job not found");
        return jobs.getFirst();
    }

    public List<Map<String, Object>> labs() {
        return db.queryForList("SELECT id, base_sha256, configuration_sha256, assessment_profile, max_file_bytes, max_submission_bytes FROM lab_versions ORDER BY id");
    }

    @Scheduled(fixedDelayString = "${bfl.sweep-delay-ms:15000}")
    public void expireQueued() {
        db.update("UPDATE jobs SET status = 'EXPIRED' WHERE status = 'QUEUED' AND expires_at <= clock_timestamp()");
    }
}
