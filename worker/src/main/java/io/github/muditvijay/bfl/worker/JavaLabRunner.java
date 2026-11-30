package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

import static io.github.muditvijay.bfl.worker.RunReport.Outcome;

/**
 * First local execution profile. Queue leases and durable crash recovery are separate future increments.
 */
public final class JavaLabRunner {
    public static final int SOURCE_LIMIT = 65_536;
    public static final String EXPECTED_STDOUT = "Backend Failure Lab: Java execution works!\n";
    private final WorkerConfig config;
    private final DockerClient docker;

    public JavaLabRunner(WorkerConfig config) {
        this.config = config;
        this.docker = new DockerClient(config.dockerExecutable());
    }

    public RunReport run(Path source) throws IOException, InterruptedException {
        if (!System.getProperty("os.name").equals("Linux")) {//it will only work with linux
            throw new IllegalArgumentException("Run execution inside Ubuntu/Linux");
        }
        byte[] sourceBytes = readSource(source);
        try (WorkerState state = WorkerState.open(config)) {
            DockerClient.requireSuccess(docker.command(Duration.ofSeconds(10), "image", "inspect", config.javaImage()),
                    "Approved Java image is unavailable; runs never download an image automatically");
            return execute(sourceBytes, state.user());
        }
    }

    static byte[] readSource(Path source) throws IOException {
        if (source.getFileName() == null || !source.getFileName().toString().equals("Main.java")
                || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Source must be a regular non-symlink file named Main.java");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(SOURCE_LIMIT + 1);
        }
        if (bytes.length == 0 || bytes.length > SOURCE_LIMIT) {
            throw new IllegalArgumentException("Source must contain 1 to 65,536 UTF-8 bytes");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Source must be valid UTF-8");
        }
        if (text.isBlank() || text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Source cannot be blank or contain a NUL character");
        }
        return bytes;
    }

    private RunReport execute(byte[] source, String user) throws IOException, InterruptedException {
        UUID attempt = UUID.randomUUID();
        String name = "bfl-local-" + attempt;
        Path workspace = Files.createTempDirectory(config.stateRoot(), "attempt-" + attempt + "-",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Outcome outcome = Outcome.INFRA_ERROR;
        String compiler = "";
        String stdout = "";
        String stderr = "";
        String message = "";
        boolean createAttempted = false;
        boolean cleanupSucceeded = true;
        boolean interrupted = false;

        try {
            Files.write(workspace.resolve("Main.java"), source, StandardOpenOption.CREATE_NEW);
            createAttempted = true;
            DockerClient.requireSuccess(docker.create(name, attempt, workspace, user, config.javaImage()),
                    "Container creation failed");
            DockerClient.requireSuccess(docker.command(Duration.ofSeconds(10), "start", name), "Container start failed");

            var compilation = docker.command(Duration.ofSeconds(20), "exec", name,
                    "javac", "-J-Xmx192m", "-proc:none", "-d", "/tmp", "/work/Main.java");
            compiler = compilation.stdout() + compilation.stderr();
            outcome = failureOutcome(compilation, Outcome.COMPILATION_FAILED);
            if (compilation.succeeded()) {
                var execution = docker.command(Duration.ofSeconds(5), "exec", name,
                        "java", "-Xmx128m", "-XX:ActiveProcessorCount=1", "-cp", "/tmp", "Main");
                stdout = execution.stdout();
                stderr = execution.stderr();
                outcome = failureOutcome(execution, Outcome.RUNTIME_ERROR);
                if (execution.succeeded()) {
                    outcome = assess(stdout);
                }
            }
        } catch (IOException e) {
            outcome = Outcome.INFRA_ERROR;
            message = e.getMessage();
        } catch (InterruptedException e) {
            interrupted = true;
            message = "Run interrupted; cleanup attempted";
        } finally {
            try {
                if (createAttempted) {
                    docker.removeOwned(name, attempt);
                }
                Files.deleteIfExists(workspace.resolve("Main.java"));
                Files.delete(workspace);
            } catch (IOException | InterruptedException e) {
                cleanupSucceeded = false;
                outcome = Outcome.INFRA_ERROR;
                message = "Local cleanup unconfirmed for " + name + "; inspect resources before clearing quarantine";
                Files.writeString(config.stateRoot().resolve("QUARANTINED"), message + "\n",
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                if (e instanceof InterruptedException) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException(message);
        }
        return new RunReport(attempt, outcome, sha256(source), compiler, stdout, stderr, cleanupSucceeded, message);
    }

    static Outcome assess(String stdout) {
        return EXPECTED_STDOUT.equals(stdout) ? Outcome.PASSED : Outcome.TEST_FAILED;
    }

    static Outcome failureOutcome(ProcessRunner.Result result, Outcome exitFailure) {
        return switch (result.status()) {
            case TIMED_OUT -> Outcome.TIMED_OUT;
            case OUTPUT_LIMIT_EXCEEDED -> Outcome.OUTPUT_LIMIT_EXCEEDED;
            case EXITED -> exitFailure;
        };
    }

    private static String sha256(byte[] source) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Java requires SHA-256", e);
        }
    }
}
