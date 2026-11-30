package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DockerClientTest {
    @TempDir Path directory;
    private static final String ID = "a".repeat(64);

    private DockerClient fixture(String inventory, boolean inventoryFails) throws IOException {
        Path executable = directory.resolve("docker-fixture");
        Path calls = directory.resolve("calls");
        String script = """
                #!/bin/sh
                printf '%%s\\n' "$*" >> '%s'
                if [ "$1" = 'rm' ]; then exit 0; fi
                if [ "$1" = 'container' ] && [ "$6" = 'id=%s' ]; then exit 0; fi
                printf '%%s\\n' '%s'
                exit %d
                """.formatted(calls, ID, inventory, inventoryFails ? 1 : 0);
        Files.writeString(executable, script);
        Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"));
        return new DockerClient(executable.toString());
    }

    @Test void refusesRemovalWhenTheAttemptLabelDoesNotMatch() throws Exception {
        UUID owner = UUID.randomUUID();
        var docker = fixture(ID + "|" + UUID.randomUUID(), false);
        assertThrows(IOException.class, () -> docker.removeOwned("bfl-local-" + owner, owner));
        assertFalse(Files.readString(directory.resolve("calls")).contains("rm --force"));
    }

    @Test void failedInventoryIsNotTreatedAsProofOfAbsence() throws Exception {
        UUID owner = UUID.randomUUID();
        var docker = fixture("", true);
        assertThrows(IOException.class, () -> docker.removeOwned("bfl-local-" + owner, owner));
        assertFalse(Files.readString(directory.resolve("calls")).contains("rm --force"));
    }

    @Test void removesTheVerifiedIdAndThenConfirmsItsAbsence() throws Exception {
        UUID owner = UUID.randomUUID();
        var docker = fixture(ID + "|" + owner, false);
        docker.removeOwned("bfl-local-" + owner, owner);
        String calls = Files.readString(directory.resolve("calls"));
        assertTrue(calls.contains("rm --force " + ID));
        assertTrue(calls.contains("--filter id=" + ID));
    }
}
