package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

/** Shared single-run ownership for both local execution profiles. */
public final class WorkerState implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    private final Path root;
    private final String user;

    private WorkerState(FileChannel channel, FileLock lock, Path root, String user) {
        this.channel = channel;
        this.lock = lock;
        this.root = root;
        this.user = user;
    }

    public static WorkerState open(WorkerConfig config) throws IOException, InterruptedException {
        if (!System.getProperty("os.name").equals("Linux")) {
            throw new IllegalArgumentException("Run execution inside Ubuntu/Linux");
        }
        String user = linuxUser();
        Path root = config.stateRoot();
        Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (!root.toRealPath().equals(root)) throw new IOException("State root must be canonical without symlinks");
        for (var permission : Files.getPosixFilePermissions(root)) {
            if (permission.name().startsWith("GROUP_") || permission.name().startsWith("OTHERS_")) {
                throw new IOException("State root must be private to its owner (chmod 700)");
            }
        }
        Path lockPath = root.resolve("worker.lock");
        FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null) throw new IOException("Another run owns this worker state directory");
            Files.setPosixFilePermissions(lockPath, PosixFilePermissions.fromString("rw-------"));
            if (Files.exists(root.resolve("QUARANTINED"), LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Worker is quarantined; inspect owned resources before running again");
            }
            return new WorkerState(channel, lock, root, user);
        } catch (IOException | RuntimeException e) {
            channel.close();
            if (e instanceof OverlappingFileLockException) throw new IOException("Another run owns this state directory", e);
            throw e;
        }
    }

    public Path root() { return root; }
    public String user() { return user; }

    public void quarantine(String reason) throws IOException {
        Files.writeString(root.resolve("QUARANTINED"), reason + "\n", StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
        Files.setPosixFilePermissions(root.resolve("QUARANTINED"), PosixFilePermissions.fromString("rw-------"));
    }

    private static String linuxUser() throws IOException, InterruptedException {
        var uid = ProcessRunner.run(List.of("/usr/bin/id", "-u"), Duration.ofSeconds(5), 128);
        var gid = ProcessRunner.run(List.of("/usr/bin/id", "-g"), Duration.ofSeconds(5), 128);
        if (!uid.succeeded() || !gid.succeeded() || !uid.stdout().strip().matches("[1-9][0-9]*")
                || !gid.stdout().strip().matches("[1-9][0-9]*")) {
            throw new IOException("Execution requires a non-root Linux user and group");
        }
        return uid.stdout().strip() + ":" + gid.stdout().strip();
    }

    @Override public void close() throws IOException {
        try { lock.release(); } finally { channel.close(); }
    }
}
