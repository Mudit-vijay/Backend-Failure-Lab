package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** A trusted versioned project, loaded into memory before any replacements are applied. */
public record LabDefinition(String id, String assessment, String baseSha256, String configurationSha256,
                            Map<String, String> baseFiles, Set<String> editablePaths, LabManifest.Limits limits) {
    private static final int BASE_FILE_LIMIT = 65_536;

    public static LabDefinition load(Path labRoot) throws IOException {
        Path root = canonicalDirectory(labRoot);
        String text = readText(root.resolve("lab.yaml"), 16_384);
        LabManifest manifest = LabManifest.parse(text);
        Map<String, String> base = readTree(root.resolve("base"), 1_048_576);
        String digest = fingerprint(base);
        if (!digest.equals(manifest.baseSha256())) {
            throw new IllegalArgumentException("Trusted base fingerprint does not match its manifest");
        }
        for (String path : manifest.editableFiles()) {
            if (!base.containsKey(path)) {
                throw new IllegalArgumentException("Editable path does not exist in the trusted base: " + path);
            }
        }
        return new LabDefinition(manifest.labVersionId(), manifest.assessment(), digest, sha256(text),
                Map.copyOf(base), manifest.editableFiles(), manifest.limits());
    }

    static Path canonicalDirectory(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS) || !absolute.toRealPath().equals(absolute)) {
            throw new IllegalArgumentException("Directory must exist and contain no symlink path components");
        }
        return absolute;
    }

    static void validatePath(String path) {
        if (path.isBlank() || path.startsWith("/") || path.contains("\\")
                || !path.matches("[A-Za-z0-9_./-]+")) {
            throw new IllegalArgumentException("Invalid project-relative path");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Empty, current-directory and traversal segments are forbidden");
            }
        }
    }

    static Map<String, String> readTree(Path directory, int totalLimit) throws IOException {
        return readTree(directory, BASE_FILE_LIMIT, totalLimit);
    }

    static Map<String, String> readTree(Path directory, int perFileLimit, int totalLimit) throws IOException {
        Path root = canonicalDirectory(directory);
        var files = new TreeMap<String, String>();
        int bytes = 0;
        try (var paths = Files.walk(root, 16)) {
            var iterator = paths.iterator();
            int entries = 0;
            while (iterator.hasNext()) {
                Path path = iterator.next();
                if (++entries > 256) throw new IllegalArgumentException("Project tree exceeds entry limit");
                if (Files.isSymbolicLink(path)) throw new IllegalArgumentException("Project trees cannot contain symlinks");
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    if (root.relativize(path).getNameCount() >= 16) {
                        throw new IllegalArgumentException("Project tree exceeds depth limit");
                    }
                    continue;
                }
                String relative = root.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                validatePath(relative);
                String source = readText(path, perFileLimit);
                bytes += source.getBytes(StandardCharsets.UTF_8).length;
                if (bytes > totalLimit || files.size() >= 64) {
                    throw new IllegalArgumentException("Project input exceeds its file-count or total-byte limit");
                }
                files.put(relative, source);
            }
        }
        return files;
    }

    static String readText(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Expected a regular non-symlink text file");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(limit + 1);
        }
        if (bytes.length > limit) throw new IllegalArgumentException("File exceeds byte limit");
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.indexOf('\0') >= 0) throw new IllegalArgumentException("NUL characters are forbidden");
            return text;
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IllegalArgumentException("File is not valid UTF-8");
        }
    }

    static String fingerprint(Map<String, String> files) {
        var canonical = new StringBuilder();
        for (var entry : new TreeMap<>(files).entrySet()) {
            canonical.append(entry.getKey()).append('\0').append(sha256(entry.getValue())).append('\n');
        }
        return sha256(canonical.toString());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
