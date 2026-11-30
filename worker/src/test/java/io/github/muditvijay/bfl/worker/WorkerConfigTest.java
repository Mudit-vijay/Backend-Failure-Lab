package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class WorkerConfigTest {
    @Test void trustedConfigurationCanMoveTheWorkerWithoutChangingItsCode() {
        var config = WorkerConfig.load(Map.of("BFL_DOCKER_BIN", "/opt/bin/docker",
                "BFL_JAVA_IMAGE", "registry.example/sdk@sha256:abc", "BFL_STATE_ROOT", "/srv/bfl"), Path.of("/home/operator"));
        assertEquals("/opt/bin/docker", config.dockerExecutable());
        assertEquals("registry.example/sdk@sha256:abc", config.javaImage());
        assertEquals(Path.of("/srv/bfl"), config.stateRoot());
    }

    @Test void rejectsRelativePathsAndMountDelimiterInjection() {
        Path home = Path.of("/home/operator");
        assertThrows(IllegalArgumentException.class,
                () -> WorkerConfig.load(Map.of("BFL_STATE_ROOT", "relative/path"), home));
        assertThrows(IllegalArgumentException.class,
                () -> WorkerConfig.load(Map.of("BFL_STATE_ROOT", "/tmp/state,readonly=false"), home));
        assertThrows(IllegalArgumentException.class,
                () -> WorkerConfig.load(Map.of("BFL_DOCKER_BIN", "docker"), home));
    }
}
