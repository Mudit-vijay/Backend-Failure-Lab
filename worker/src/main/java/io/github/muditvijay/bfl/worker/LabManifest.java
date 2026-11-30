package io.github.muditvijay.bfl.worker;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.*;

/** Strict, bounded YAML policy supplied by the lab author, never by a learner submission. */
public record LabManifest(String labVersionId, String assessment, String baseSha256,
                          Set<String> editableFiles, Limits limits) {
    public record Limits(int maxFileBytes, int maxSubmissionBytes) { }
    public static final int MAX_FILE_BYTES = 1_048_576;
    public static final int MAX_SUBMISSION_BYTES = 4_194_304;

    public static LabManifest parse(String text) {
        if (text.length() > 16_384) throw new IllegalArgumentException("Lab YAML exceeds size limit");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setAllowRecursiveKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(16);
        options.setCodePointLimit(16_384);
        Object document;
        try {
            document = new Yaml(new SafeConstructor(options)).load(text);
        } catch (YAMLException e) {
            throw new IllegalArgumentException("Invalid lab YAML; duplicate keys, unsafe tags and collection aliases are forbidden");
        }
        Map<?, ?> root = mapping(document, Set.of("schemaVersion", "labVersionId", "assessment", "baseSha256", "editableFiles", "limits"));
        if (integer(root.get("schemaVersion"), "schemaVersion", 1) != 1) {
            throw new IllegalArgumentException("Unsupported lab YAML schema version");
        }
        String id = string(root.get("labVersionId"), "labVersionId");
        if (!id.matches("[a-z0-9][a-z0-9-]{0,79}")) throw new IllegalArgumentException("Invalid lab version ID");
        String assessment = string(root.get("assessment"), "assessment");
        if (!assessment.equals("spring-idempotency")) {
            throw new IllegalArgumentException("Unsupported assessment profile; a YAML name does not implement a new grader");
        }
        String digest = string(root.get("baseSha256"), "baseSha256");
        if (!digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid base fingerprint");
        if (!(root.get("editableFiles") instanceof List<?> paths) || paths.isEmpty() || paths.size() > 64) {
            throw new IllegalArgumentException("editableFiles must list 1 to 64 existing Java source paths");
        }
        Set<String> editable = new LinkedHashSet<>();
        for (Object value : paths) {
            String path = string(value, "editableFiles entry");
            LabDefinition.validatePath(path);
            if (!path.startsWith("src/main/java/") || !path.endsWith(".java") || !editable.add(path)) {
                throw new IllegalArgumentException("Editable files must be unique Java sources under src/main/java/");
            }
        }
        Map<?, ?> values = mapping(root.get("limits"), Set.of("maxFileBytes", "maxSubmissionBytes"));
        int perFile = integer(values.get("maxFileBytes"), "maxFileBytes", MAX_FILE_BYTES);
        int total = integer(values.get("maxSubmissionBytes"), "maxSubmissionBytes", MAX_SUBMISSION_BYTES);
        if (perFile > total) throw new IllegalArgumentException("Submission limit cannot be smaller than per-file limit");
        return new LabManifest(id, assessment, digest, Set.copyOf(editable), new Limits(perFile, total));
    }

    private static Map<?, ?> mapping(Object value, Set<String> fields) {
        if (!(value instanceof Map<?, ?> map) || !map.keySet().equals(fields)) {
            throw new IllegalArgumentException("Lab YAML has missing, unknown or incorrectly typed mapping fields");
        }
        return map;
    }

    private static String string(Object value, String field) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(field + " must be a nonempty string");
        }
        return text;
    }

    private static int integer(Object value, String field, int maximum) {
        if (!(value instanceof Integer number) || number < 1 || number > maximum) {
            throw new IllegalArgumentException(field + " must be a positive integer no greater than " + maximum);
        }
        return number;
    }
}
