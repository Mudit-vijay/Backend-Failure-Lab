package io.github.muditvijay.bfl.worker;

import java.util.UUID;

public record RunReport(UUID attemptId, Outcome outcome, String sourceSha256, String compilerOutput,
                        String stdout, String stderr, boolean cleanupSucceeded, String message) {
    public enum Outcome {
        PASSED(0), TEST_FAILED(10), COMPILATION_FAILED(11), RUNTIME_ERROR(12),
        TIMED_OUT(13), OUTPUT_LIMIT_EXCEEDED(14), STARTUP_FAILED(15), INTERRUPTED(16), INFRA_ERROR(20);

        private final int exitCode;

        Outcome(int exitCode) { this.exitCode = exitCode; }

        public int exitCode() { return exitCode; }
    }
}
