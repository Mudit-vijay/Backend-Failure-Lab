package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Linux durability: force bytes, atomic same-directory rename, then force the parent directory. */
final class DurableFiles {
    private DurableFiles() { }

    static void directory(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            forceDirectory(path.getParent());
        }
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
            throw new IOException("State directory is not canonical: " + path.getFileName());
        }
        for (var permission : Files.getPosixFilePermissions(path)) {
            if (permission.name().startsWith("GROUP_") || permission.name().startsWith("OTHERS_")) {
                throw new IOException("State subdirectory must be private");
            }
        }
    }

    static void write(Path destination, byte[] bytes, boolean replace) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            read(destination, 1_048_576);
            if (!replace) throw new IOException("Refusing to overwrite immutable state file");
        }
        Path temporary = Files.createTempFile(destination.getParent(), ".write-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // No fallback to non-atomic replacement: fail closed on unsupported filesystems.
            if (replace) Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(destination.getParent());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static byte[] read(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Expected regular state file");
        byte[] bytes;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { bytes = input.readNBytes(limit + 1); }
        if (bytes.length > limit) throw new IOException("State file exceeds size limit");
        return bytes;
    }

    static void forceDirectory(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.READ)) { channel.force(true); }
    }

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
