package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class TrackedCleanupTest {
    @TempDir Path directory;
    private final String container = "a".repeat(64);

    private DockerClient fixture(String response, int exit) throws IOException {
        Path executable = directory.resolve("docker");
        String script = "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + directory.resolve("calls") + "'\n"
                + "if [ \"$1\" = rm ]; then exit 0; fi\n"
                + "if [ -f '" + directory.resolve("queried") + "' ]; then exit 0; fi\n"
                + "touch '" + directory.resolve("queried") + "'\nprintf '%s\\n' '" + response + "'\nexit " + exit + "\n";
        Files.writeString(executable, script);
        Files.setPosixFilePermissions(executable, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        return new DockerClient(executable.toString());
    }

    @Test void nameWithoutMatchingStateIdentityCannotBeRemoved() throws Exception {
        UUID id = UUID.randomUUID(), owner = UUID.randomUUID(); String name = "bfl-local-" + id;
        var docker = fixture(container + "|" + name + "|" + id + "|" + UUID.randomUUID() + "|local-java-worker", 0);
        var resource = new AttemptJournal.Resource(name, "local-java-worker", null);
        assertThrows(IOException.class, () -> docker.removeTracked(resource, id, owner));
        assertFalse(Files.readString(directory.resolve("calls")).contains("rm --force"));
    }

    @Test void persistedIdPreventsDeletingAReplacementContainer() throws Exception {
        UUID id = UUID.randomUUID(), owner = UUID.randomUUID(); String name = "bfl-local-" + id;
        var docker = fixture("b".repeat(64) + "|" + name + "|" + id + "|" + owner + "|local-java-worker", 0);
        assertThrows(IOException.class, () -> docker.removeTracked(new AttemptJournal.Resource(name, "local-java-worker", container), id, owner));
        assertFalse(Files.readString(directory.resolve("calls")).contains("rm --force"));
    }

    @Test void preCheckpointResourceCanBeReconciledByAllOwnershipLabels() throws Exception {
        UUID id = UUID.randomUUID(), owner = UUID.randomUUID(); String name = "bfl-local-" + id;
        var docker = fixture(container + "|" + name + "|" + id + "|" + owner + "|local-java-worker", 0);
        docker.removeTracked(new AttemptJournal.Resource(name, "local-java-worker", null), id, owner);
        assertTrue(Files.readString(directory.resolve("calls")).contains("rm --force " + container));
    }

    @Test void failedInventoryDoesNotProveAbsence() throws Exception {
        UUID id = UUID.randomUUID(); var docker = fixture("", 1);
        assertThrows(IOException.class, () -> docker.removeTracked(new AttemptJournal.Resource("bfl-local-" + id, "local-java-worker", null), id, UUID.randomUUID()));
        assertFalse(Files.readString(directory.resolve("calls")).contains("rm --force"));
    }
}
