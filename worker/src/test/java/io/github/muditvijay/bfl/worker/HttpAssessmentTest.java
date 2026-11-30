package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class HttpAssessmentTest {
    private static final String A = "00000000-0000-4000-8000-000000000001";
    private static final String B = "00000000-0000-4000-8000-000000000002";
    private static final String C = "00000000-0000-4000-8000-000000000003";

    private String observation(String name, int status, String body) {
        return "OBS\t" + name + "\t" + status + "\t"
                + Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8)) + "\n";
    }

    private String reference() {
        StringBuilder text = new StringBuilder("BFL_READY\n");
        text.append(observation("create", 200, A)).append(observation("replay", 200, A));
        text.append(observation("conflict", 409, "conflict")).append(observation("after_conflict", 200, A));
        text.append(observation("independent", 200, B)).append(observation("count_before", 200, "2"));
        for (int i = 0; i < 16; i++) text.append(observation("concurrent_" + i, 200, C));
        text.append(observation("count_after", 200, "3"));
        for (String name : new String[]{"invalid_missing", "invalid_blank", "invalid_item", "invalid_quantity"}) {
            text.append(observation(name, 400, "invalid"));
        }
        return text.append(observation("count_final", 200, "3")).toString();
    }

    @Test void acceptsCompleteCorrectObservations() {
        var tests = HttpAssessment.assess(reference());
        assertEquals(7, tests.size());
        assertTrue(tests.stream().allMatch(ProjectReport.TestResult::passed));
    }

    @Test void incompleteOrDuplicateObservationsCannotAwardAPass() {
        assertThrows(IllegalArgumentException.class, () -> HttpAssessment.assess("BFL_READY\n"));
        assertThrows(IllegalArgumentException.class, () -> HttpAssessment.assess(reference() + observation("create", 200, A)));
        assertThrows(IllegalArgumentException.class, () -> HttpAssessment.assess("PASSED\n"));
    }

    @Test void detectsDifferentIdsUnderConcurrentRetries() {
        String observations = reference().replace(observation("concurrent_15", 200, C), observation("concurrent_15", 200, B));
        var tests = HttpAssessment.assess(observations);
        assertFalse(tests.stream().filter(test -> test.name().equals("concurrent_retries")).findFirst().orElseThrow().passed());
    }

    @Test void aSuccessfulConflictStatusDoesNotHideMutation() {
        String observations = reference().replace(observation("after_conflict", 200, A), observation("after_conflict", 200, B));
        var tests = HttpAssessment.assess(observations);
        assertFalse(tests.stream().filter(test -> test.name().equals("conflict_without_mutation")).findFirst().orElseThrow().passed());
    }

    @Test void missingOfflineDependenciesAreInfrastructureFailureRatherThanCompilerError() {
        var missing = new ProcessRunner.Result(ProcessRunner.Status.EXITED, 1, "[ERROR] DependencyResolutionException", "", 1);
        var syntax = new ProcessRunner.Result(ProcessRunner.Status.EXITED, 1, "[ERROR] COMPILATION ERROR", "", 1);
        assertEquals(RunReport.Outcome.INFRA_ERROR, ProjectLabRunner.buildOutcome(missing));
        assertEquals(RunReport.Outcome.COMPILATION_FAILED, ProjectLabRunner.buildOutcome(syntax));
    }
}
