package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** Complete replacements for approved paths; no patch execution, deletion, renaming or arbitrary uploads. */
public record ProjectWorkspace(Path path, String sourceSha256, int changedFiles) {
    public static Map<String, String> assemble(LabDefinition lab, Map<String, String> changes) {
        if (changes.size() > lab.editablePaths().size()) {
            throw new IllegalArgumentException("Too many changed files");
        }
        int total = 0;
        for (var entry : changes.entrySet()) {
            LabDefinition.validatePath(entry.getKey());
            if (!lab.editablePaths().contains(entry.getKey())) {
                throw new IllegalArgumentException("File is not editable: " + entry.getKey());
            }
            String source = entry.getValue();
            int bytes = source.getBytes(StandardCharsets.UTF_8).length;
            total += bytes;
            if (source.isBlank() || source.indexOf('\0') >= 0 || bytes > lab.limits().maxFileBytes()
                    || total > lab.limits().maxSubmissionBytes()) {
                throw new IllegalArgumentException("Changed source is invalid or exceeds its byte limit");
            }
        }
        var project = new TreeMap<>(lab.baseFiles());
        project.putAll(changes);
        return Map.copyOf(project);
    }

    public static ProjectWorkspace prepare(LabDefinition lab, Path changesDirectory, Path stateRoot, UUID attempt)
            throws IOException {
        Map<String, String> changes = LabDefinition.readTree(changesDirectory,
                lab.limits().maxFileBytes(), lab.limits().maxSubmissionBytes());
        Map<String, String> assembled = assemble(lab, changes);
        return prepare(assembled, changes.size(), stateRoot, attempt);
    }

    static ProjectWorkspace prepare(Map<String, String> assembled, int changedFiles, Path stateRoot, UUID attempt)
            throws IOException {
        Path workspace = stateRoot.resolve("work-" + attempt);
        Files.createDirectory(workspace, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        try {
            for (var entry : assembled.entrySet()) {
                Path destination = workspace.resolve(entry.getKey());
                Files.createDirectories(destination.getParent());
                Files.writeString(destination, entry.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException e) {
            // No container exists yet; preserve any cleanup failure as a suppressed cause.
            try { remove(workspace, stateRoot, attempt); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
        return new ProjectWorkspace(workspace, LabDefinition.fingerprint(assembled), changedFiles);
    }

    public void remove(Path stateRoot, UUID attempt) throws IOException {
        remove(path, stateRoot, attempt);
    }

    private static void remove(Path path, Path stateRoot, UUID attempt) throws IOException {
        if (!path.getParent().equals(stateRoot) || !path.getFileName().toString().equals("work-" + attempt)) {
            throw new IOException("Refusing workspace removal outside this attempt");
        }
        try (var paths = Files.walk(path)) {
            for (Path item : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
        }
    }
}
