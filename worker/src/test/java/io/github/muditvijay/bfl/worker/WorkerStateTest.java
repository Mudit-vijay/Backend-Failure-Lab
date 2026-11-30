package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class WorkerStateTest {
    @TempDir Path temporary;

    private WorkerConfig config() {
        return new WorkerConfig("/usr/bin/docker", "eclipse-temurin:21-jdk-jammy", temporary.resolve("state"));
    }

    @Test void overlappingRunsAreRejectedAndClosingReleasesOwnership() throws Exception {
        try (var first = WorkerState.open(config())) {
            assertThrows(IOException.class, () -> WorkerState.open(config()));
        }
        try (var second = WorkerState.open(config())) {
            assertNotNull(second.user());
        }
    }

    @Test void quarantineSurvivesProcessOwnershipRelease() throws Exception {
        try (var state = WorkerState.open(config())) { state.quarantine("controlled cleanup uncertainty"); }
        assertThrows(IOException.class, () -> WorkerState.open(config()));
    }
}
