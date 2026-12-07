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
        return open(config, false);
    }

    static WorkerState open(WorkerConfig config, boolean recovery) throws IOException, InterruptedException {
        if (!System.getProperty("os.name").equals("Linux")) {
            throw new IllegalArgumentException("Run execution inside Ubuntu/Linux");
        }
        String user = linuxUser();
        Path root = config.stateRoot();
        Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (!root.toRealPath().equals(root)) throw new IOException("State root must be canonical without symlinks");
        // Persist newly created directory entries up to an existing filesystem root.
        for (Path parent = root; parent != null; parent = parent.getParent()) DurableFiles.forceDirectory(parent);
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
            if (!recovery && Files.exists(root.resolve("QUARANTINED"), LinkOption.NOFOLLOW_LINKS)) {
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
        Path marker = root.resolve("QUARANTINED");
        // Never replace an operator/legacy quarantine with an automatically clearable one.
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        DurableFiles.write(marker, (reason + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8), false);
    }

    void clearRecoveryQuarantine() throws IOException {
        Path marker = root.resolve("QUARANTINED");
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        String reason = new String(DurableFiles.read(marker, 4096), java.nio.charset.StandardCharsets.UTF_8);
        if (!reason.startsWith("RECOVERY_REQUIRED:")) {
            throw new IOException("Operator/legacy quarantine requires investigation; not cleared automatically");
        }
        Files.delete(marker);
        DurableFiles.forceDirectory(root);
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
