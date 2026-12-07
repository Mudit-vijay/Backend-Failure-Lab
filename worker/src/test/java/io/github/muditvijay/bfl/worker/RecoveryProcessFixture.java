package io.github.muditvijay.bfl.worker;

import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/** Test-only crash checkpoints. Never packaged into the worker JAR or enabled by a learner option. */
public final class RecoveryProcessFixture {
    public static void main(String[] args) throws Exception {
        var config = WorkerConfig.load(System.getenv(), Path.of(System.getProperty("user.home")));
        var docker = new DockerClient(config.dockerExecutable());
        try (var state = WorkerState.open(config)) {
            var store = new AttemptStore(state);
            UUID id = UUID.randomUUID();
            String hash = "a".repeat(64);
            String image = docker.pinImage(config.javaImage());
            store.begin(id, "hello", "hello-java-v1", hash, hash, hash, image);
            Files.createDirectory(store.workspace(id));
            Files.writeString(store.workspace(id).resolve("Main.java"), "// retained fixture snapshot");
            if (!args[0].equals("workspace-only")) {
                String name = "bfl-local-" + id;
                store.intent(id, name, "local-java-worker");
                var creation = docker.createTracked(name, id, store.workspace(id), state.user(), image, store.stateId());
                DockerClient.requireSuccess(creation, "Fixture create failed");
                if (!args[0].equals("uncheckpointed-container")) store.created(id, name, creation.stdout().strip());
                DockerClient.requireSuccess(docker.command(Duration.ofSeconds(10), "start", name), "Fixture start failed");
            }
            if (args[0].equals("saved-assessment")) {
                store.saveAssessment(id, Map.of("outcome", "TEST_FAILED", "message", "durable-checkpoint-fixture", "tests", List.of()));
            } else store.phase(id, AttemptJournal.Phase.RUNNING);
            System.out.println("READY " + id);
            System.out.flush();
            Thread.sleep(120_000);
        }
    }
}
