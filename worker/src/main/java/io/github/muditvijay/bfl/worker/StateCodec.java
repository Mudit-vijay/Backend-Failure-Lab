package io.github.muditvijay.bfl.worker;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only scalar/list/map state. SafeConstructor never instantiates a class named by a stored tag. */
final class StateCodec {
    private StateCodec() { }
    static final int LIMIT = 524_288;

    static byte[] encode(Map<String, Object> value) throws IOException {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        byte[] bytes = new Yaml(options).dump(value).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IOException("Persisted state exceeds size limit");
        return bytes;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> decode(byte[] bytes) throws IOException {
        if (bytes.length > LIMIT) throw new IOException("Persisted state exceeds size limit");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(12);
        options.setCodePointLimit(LIMIT);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            Object value = new Yaml(new SafeConstructor(options)).load(text);
            if (!(value instanceof Map<?, ?> map) || map.keySet().stream().anyMatch(key -> !(key instanceof String))) {
                throw new IOException("State document must be a string-keyed mapping");
            }
            return (Map<String, Object>) value;
        } catch (RuntimeException | java.nio.charset.CharacterCodingException e) { throw new IOException("Invalid persisted state", e); }
    }

    static Map<String, Object> journal(AttemptJournal journal) {
        var value = new LinkedHashMap<String, Object>();
        value.put("schemaVersion", journal.schemaVersion()); value.put("revision", journal.revision());
        value.put("attemptId", journal.attemptId().toString()); value.put("stateId", journal.stateId().toString());
        value.put("profile", journal.profile()); value.put("labId", journal.labId());
        value.put("baseSha256", journal.baseSha256()); value.put("configurationSha256", journal.configurationSha256());
        value.put("sourceSha256", journal.sourceSha256()); value.put("imageId", journal.imageId());
        value.put("workspace", journal.workspace()); value.put("phase", journal.phase().name());
        var resources = new ArrayList<Map<String, Object>>();
        for (var resource : journal.containers()) {
            var item = new LinkedHashMap<String, Object>();
            item.put("name", resource.name()); item.put("component", resource.component()); item.put("containerId", resource.containerId());
            resources.add(item);
        }
        value.put("containers", resources); value.put("assessmentSha256", journal.assessmentSha256());
        value.put("resultSha256", journal.resultSha256()); value.put("delivery", journal.delivery().name());
        return value;
    }

    static AttemptJournal journal(Map<String, Object> value) throws IOException {
        try {
            if (!value.keySet().equals(Set.of("schemaVersion", "revision", "attemptId", "stateId", "profile", "labId",
                    "baseSha256", "configurationSha256", "sourceSha256", "imageId", "workspace", "phase", "containers",
                    "assessmentSha256", "resultSha256", "delivery"))) throw new IOException("Journal fields mismatch");
            if (!(value.get("schemaVersion") instanceof Integer schema) || schema != 1
                    || !(value.get("revision") instanceof Integer || value.get("revision") instanceof Long)) {
                throw new IOException("Unsupported journal schema or revision type");
            }
            if (!(value.get("containers") instanceof List<?> entries) || entries.size() > 2) throw new IOException("Invalid resources");
            var containers = new ArrayList<AttemptJournal.Resource>();
            for (Object entry : entries) {
                if (!(entry instanceof Map<?, ?> map) || !map.keySet().equals(Set.of("name", "component", "containerId"))) {
                    throw new IOException("Invalid resource record");
                }
                containers.add(new AttemptJournal.Resource((String) map.get("name"), (String) map.get("component"), (String) map.get("containerId")));
            }
            return new AttemptJournal(((Number) value.get("schemaVersion")).intValue(), ((Number) value.get("revision")).longValue(),
                    UUID.fromString(text(value, "attemptId")), UUID.fromString(text(value, "stateId")), text(value, "profile"),
                    text(value, "labId"), text(value, "baseSha256"), text(value, "configurationSha256"), text(value, "sourceSha256"),
                    text(value, "imageId"), text(value, "workspace"), AttemptJournal.Phase.valueOf(text(value, "phase")), containers,
                    (String) value.get("assessmentSha256"), (String) value.get("resultSha256"),
                    AttemptJournal.Delivery.valueOf(text(value, "delivery")));
        } catch (RuntimeException e) { throw new IOException("Invalid journal field type", e); }
    }

    static String text(Map<String, Object> map, String key) throws IOException {
        if (!(map.get(key) instanceof String text) || text.isBlank()) throw new IOException("Missing state field: " + key);
        return text;
    }

    static Map<String, Object> report(RunReport report) {
        var value = new LinkedHashMap<String, Object>();
        value.put("outcome", report.outcome().name()); value.put("compilerOutput", report.compilerOutput());
        value.put("stdout", report.stdout()); value.put("stderr", report.stderr()); value.put("message", report.message());
        value.put("tests", List.of());
        return value;
    }

    static Map<String, Object> report(ProjectReport report) {
        var value = new LinkedHashMap<String, Object>();
        value.put("outcome", report.outcome().name()); value.put("compilerOutput", report.compilerOutput());
        value.put("applicationLog", report.applicationLog()); value.put("message", report.message());
        value.put("changedFiles", report.changedFiles());
        value.put("tests", report.tests().stream().map(test -> Map.of("name", test.name(), "passed", test.passed(), "message", test.message())).toList());
        return value;
    }
}
