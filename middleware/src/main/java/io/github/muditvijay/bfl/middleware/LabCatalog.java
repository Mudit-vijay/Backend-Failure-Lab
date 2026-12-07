package io.github.muditvijay.bfl.middleware;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Only the published starter is public; graders, reference answers and host files are not served. */
@Service
public class LabCatalog {
    public record SourceFile(String path, String content, boolean editable) { }
    public record Requirement(String id, String title, String detail) { }
    public record PublicLab(String id, String baseSha256, String configurationSha256, int maxFileBytes,
                            int maxSubmissionBytes, List<SourceFile> files, String title, String topic,
                            String difficulty, String duration, String language, String framework,
                            String number, String summary, String description, List<String> hints,
                            List<Requirement> requirements) { }
    private record RegisteredFile(String hash, boolean editable) { }
    private final JdbcTemplate db;
    private final JsonMapper json;
    public LabCatalog(JdbcTemplate db, JsonMapper json) { this.db = db; this.json = json; }

    public PublicLab get(String id) {
        if (id == null || !id.matches("[a-z0-9][a-z0-9-]{0,99}")) throw missing();
        var rows = db.queryForList("SELECT * FROM lab_versions WHERE id = ?", id);
        if (rows.isEmpty()) throw missing();
        try (var input = new ClassPathResource("catalog/" + id + ".json").getInputStream()) {
            byte[] bytes = input.readNBytes(2 * 1024 * 1024 + 1);
            if (bytes.length > 2 * 1024 * 1024) throw unavailable();
            PublicLab lab = json.readValue(bytes, PublicLab.class);
            var row = rows.getFirst();
            if (!id.equals(lab.id()) || !lab.baseSha256().equals(row.get("base_sha256"))
                    || !lab.configurationSha256().equals(row.get("configuration_sha256"))
                    || lab.maxFileBytes() != ((Number) row.get("max_file_bytes")).intValue()
                    || lab.maxSubmissionBytes() != ((Number) row.get("max_submission_bytes")).intValue()) throw unavailable();
            var registered = new TreeMap<String, RegisteredFile>();
            db.query("SELECT * FROM lab_files WHERE lab_version_id = ?", rs -> {
                registered.put(rs.getString("relative_path"), new RegisteredFile(rs.getString("base_sha256"), rs.getBoolean("editable")));
            }, id);
            var digests = new TreeMap<String, String>();
            var seen = new HashSet<String>();
            if (lab.files() == null || lab.files().size() != registered.size()) throw unavailable();
            for (var file : lab.files()) {
                RegisteredFile expected = registered.get(file.path());
                String hash = SubmissionIdentity.sha256(SubmissionIdentity.utf8(file.content()));
                if (!seen.add(file.path()) || expected == null || !hash.equals(expected.hash()) || file.editable() != expected.editable()) throw unavailable();
                digests.put(file.path(), hash);
            }
            if (!SubmissionIdentity.assembled(digests).equals(lab.baseSha256())) throw unavailable();
            return lab;
        } catch (IOException | IllegalArgumentException | NullPointerException e) {
            throw unavailable();
        }
    }
    private static ApiException missing() { return new ApiException(404, "LAB_NOT_FOUND", "Published lab not found"); }
    private static ApiException unavailable() { return new ApiException(503, "LAB_UNAVAILABLE", "The published starter does not match its registered policy"); }
}
