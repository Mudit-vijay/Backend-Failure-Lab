package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ProcessRunnerTest {
    private List<String> fixture(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), ProcessFixture.class.getName(), mode);
    }

    @Test void drainsBothPipesBeyondTheirCapacityWithoutDeadlock() throws Exception {
        var result = ProcessRunner.run(fixture("both"), Duration.ofSeconds(10), 300_000);
        assertTrue(result.succeeded());
        assertEquals(140_000, result.stdout().length());
        assertEquals(120_000, result.stderr().length());
    }

    @Test void preservesFailureExitCodeAndDiagnostics() throws Exception {
        var result = ProcessRunner.run(fixture("fail"), Duration.ofSeconds(10), 1024);
        assertEquals(ProcessRunner.Status.EXITED, result.status());
        assertEquals(7, result.exitCode());
        assertTrue(result.stderr().contains("fixture failure"));
        assertFalse(result.succeeded());
    }

    @Test void terminatesAChildThatExceedsItsDeadline() throws Exception {
        var result = ProcessRunner.run(fixture("sleep"), Duration.ofMillis(250), 1024);
        assertEquals(ProcessRunner.Status.TIMED_OUT, result.status());
        assertFalse(result.succeeded());
        assertTrue(result.durationMs() < 7000, "Timeout must not wait for the full child sleep");
    }

    @Test void boundsOutputInsteadOfAccumulatingAnUnboundedStream() throws Exception {
        var result = ProcessRunner.run(fixture("flood"), Duration.ofSeconds(10), 4096);
        assertEquals(ProcessRunner.Status.OUTPUT_LIMIT_EXCEEDED, result.status());
        int captured = result.stdout().getBytes(StandardCharsets.UTF_8).length
                + result.stderr().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(captured <= 4096);
        assertFalse(result.succeeded());
    }
}
