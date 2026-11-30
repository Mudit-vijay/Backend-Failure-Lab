package io.github.muditvijay.bfl.worker;

import java.util.List;
import java.util.UUID;

public record ProjectReport(UUID attemptId, String labId, String baseSha256, String configurationSha256, String sourceSha256, int changedFiles,
                            RunReport.Outcome outcome, String compilerOutput, String applicationLog,
                            List<TestResult> tests, boolean cleanupSucceeded, String message) {
    public record TestResult(String name, boolean passed, String message) { }
}
