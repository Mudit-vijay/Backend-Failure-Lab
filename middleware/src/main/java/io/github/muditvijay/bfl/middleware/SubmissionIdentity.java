package io.github.muditvijay.bfl.middleware;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** Versioned request identity is separate from the worker's assembled source identity. */
public final class SubmissionIdentity {
    private SubmissionIdentity() { }

    public static byte[] utf8(String text) {
        if (text == null || text.indexOf('\0') >= 0) throw ApiException.invalid("Missing text or forbidden NUL character");
        try {
            var buffer = StandardCharsets.UTF_8.newEncoder().encode(java.nio.CharBuffer.wrap(text));
            byte[] bytes = new byte[buffer.remaining()]; buffer.get(bytes); return bytes;
        } catch (CharacterCodingException e) { throw ApiException.invalid("Text must be valid Unicode"); }
    }

    public static String sha256(byte[] bytes) { return HexFormat.of().formatHex(digest().digest(bytes)); }

    public static String request(String labId, String configurationHash, Map<String, String> files) {
        var hash = digest();
        field(hash, "bfl-submission-v1"); field(hash, labId); field(hash, configurationHash);
        hash.update(ByteBuffer.allocate(4).putInt(files.size()).array());
        new TreeMap<>(files).forEach((path, content) -> { field(hash, path); field(hash, sha256(utf8(content))); });
        return HexFormat.of().formatHex(hash.digest());
    }

    public static String assembled(Map<String, String> fileDigests) {
        var canonical = new StringBuilder();
        new TreeMap<>(fileDigests).forEach((path, hash) -> canonical.append(path).append('\0').append(hash).append('\n'));
        return sha256(utf8Canonical(canonical.toString()));
    }

    private static byte[] utf8Canonical(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static void field(MessageDigest hash, String value) {
        byte[] bytes = utf8(value);
        hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array()); hash.update(bytes);
    }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
