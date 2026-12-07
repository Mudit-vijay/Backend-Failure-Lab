package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Only the trusted runner constructs these commands; learner source is never interpolated. */
public final class DockerClient {
    public static final int OUTPUT_LIMIT = 65_536;
    private final String executable;

    public DockerClient(String executable) { this.executable = executable; }

    public ProcessRunner.Result command(Duration timeout, String... arguments)
            throws IOException, InterruptedException {
        var command = new ArrayList<String>();
        command.add(executable);
        command.addAll(List.of(arguments));
        return ProcessRunner.run(command, timeout, OUTPUT_LIMIT);
    }

    static List<String> createArguments(String name, UUID attempt, Path workspace, String user, String image) {
        return List.of("create", "--pull=never", "--name", name,
                "--label", "bfl.component=local-java-worker", "--label", "bfl.attempt=" + attempt,
                "--network", "none", "--cpus", "1", "--memory", "512m", "--memory-swap", "512m",
                "--pids-limit", "128", "--cap-drop", "ALL", "--security-opt", "no-new-privileges=true",
                "--read-only", "--user", user, "--workdir", "/work",
                "--mount", "type=bind,src=" + workspace + ",dst=/work,readonly",
                "--tmpfs", "/tmp:rw,nosuid,nodev,size=64m,mode=1777",
                image, "sleep", "120");
    }

    public ProcessRunner.Result create(String name, UUID attempt, Path workspace, String user, String image)
            throws IOException, InterruptedException {
        var arguments = createArguments(name, attempt, workspace, user, image);
        return command(Duration.ofSeconds(20), arguments.toArray(String[]::new));
    }

    ProcessRunner.Result createTracked(String name, UUID attempt, Path workspace, String user, String image, UUID stateId)
            throws IOException, InterruptedException {
        var arguments = new ArrayList<>(createArguments(name, attempt, workspace, user, image));
        arguments.addAll(1, List.of("--label", "bfl.state=" + stateId));
        return command(Duration.ofSeconds(20), arguments.toArray(String[]::new));
    }

    String pinImage(String image) throws IOException, InterruptedException {
        var result = command(Duration.ofSeconds(10), "image", "inspect", "--format", "{{.Id}}", image);
        requireSuccess(result, "Approved image is unavailable; no automatic pull");
        String id = result.stdout().strip();
        if (!id.matches("sha256:[a-f0-9]{64}")) throw new IOException("Invalid image identity");
        return id;
    }

    void removeTracked(AttemptJournal.Resource resource, UUID attempt, UUID stateId) throws IOException, InterruptedException {
        var arguments = new ArrayList<>(List.of("container", "ls", "-a", "--no-trunc", "--filter"));
        arguments.add(resource.containerId() == null ? "name=^/" + resource.name() + "$" : "id=" + resource.containerId());
        arguments.addAll(List.of("--format", "{{.ID}}|{{.Names}}|{{.Label \"bfl.attempt\"}}|{{.Label \"bfl.state\"}}|{{.Label \"bfl.component\"}}"));
        var result = command(Duration.ofSeconds(10), arguments.toArray(String[]::new));
        requireSuccess(result, "Cannot inspect tracked container");
        String entry = result.stdout().strip();
        if (entry.isEmpty()) return;
        String[] fields = entry.split("\\|", -1);
        if (fields.length != 5 || !fields[0].matches("[a-f0-9]{64}") || !fields[1].equals(resource.name())
                || !fields[2].equals(attempt.toString()) || !fields[3].equals(stateId.toString())
                || !fields[4].equals(resource.component())
                || resource.containerId() != null && !fields[0].equals(resource.containerId())) {
            throw new IOException("Tracked container ownership mismatch; no removal performed");
        }
        requireSuccess(command(Duration.ofSeconds(10), "rm", "--force", fields[0]), "Tracked removal failed");
        var remaining = command(Duration.ofSeconds(10), "container", "ls", "-a", "--no-trunc", "--filter",
                "id=" + fields[0], "--format", "{{.ID}}");
        requireSuccess(remaining, "Cannot confirm tracked removal");
        if (!remaining.stdout().isBlank()) throw new IOException("Tracked container remains after removal");
    }

    public void removeOwned(String name, UUID attempt) throws IOException, InterruptedException {
        // Listing failure is never interpreted as proof that a container is absent.
        var inventory = command(Duration.ofSeconds(10), "container", "ls", "-a", "--no-trunc",
                "--filter", "name=^/" + name + "$", "--format", "{{.ID}}|{{.Label \"bfl.attempt\"}}");
        requireSuccess(inventory, "Cannot inspect owned container for cleanup");
        String entry = inventory.stdout().strip();
        if (entry.isEmpty()) {
            return;
        }
        String[] fields = entry.split("\\|", -1);
        if (fields.length != 2 || !fields[0].matches("[a-f0-9]{64}") || !fields[1].equals(attempt.toString())) {
            throw new IOException("Container ownership mismatch; no removal performed");
        }
        requireSuccess(command(Duration.ofSeconds(10), "rm", "--force", fields[0]), "Container removal failed");
        var remaining = command(Duration.ofSeconds(10), "container", "ls", "-a", "--no-trunc",
                "--filter", "id=" + fields[0], "--format", "{{.ID}}");
        requireSuccess(remaining, "Cannot confirm container removal");
        if (!remaining.stdout().isBlank()) {
            throw new IOException("Container still exists after removal");
        }
    }

    static void requireSuccess(ProcessRunner.Result result, String message) throws IOException {
        if (!result.succeeded()) {
            throw new IOException(message + " (status=" + result.status() + ", exit=" + result.exitCode() + ")");
        }
    }
}
