package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class JavaLabRunnerTest {
    @TempDir Path directory;

    @Test void sourceLimitUsesUtf8BytesRatherThanCharacterCount() throws Exception {
        Path source = directory.resolve("Main.java");
        Files.writeString(source, "界".repeat(22_000));
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(source));
    }

    @Test void rejectsMalformedUtf8AndNulInsteadOfSilentlyChangingSource() throws Exception {
        Path source = directory.resolve("Main.java");
        Files.write(source, new byte[]{(byte) 0xc3, (byte) 0x28});
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(source));
        Files.writeString(source, "public class Main {}\0");
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(source));
    }

    @Test void acceptsTheExactByteLimitButRejectsAnExtraByte() throws Exception {
        Path source = directory.resolve("Main.java");
        Files.writeString(source, "x".repeat(JavaLabRunner.SOURCE_LIMIT));
        assertEquals(JavaLabRunner.SOURCE_LIMIT, JavaLabRunner.readSource(source).length);
        Files.writeString(source, "x".repeat(JavaLabRunner.SOURCE_LIMIT + 1));
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(source));
    }

    @Test void rejectsSymlinksAndDifferentFileNames() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(Path.of("/")));
        Path original = directory.resolve("Other.java");
        Files.writeString(original, "public class Main {}");
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(original));
        Path link = directory.resolve("Main.java");
        Files.createSymbolicLink(link, original);
        assertThrows(IllegalArgumentException.class, () -> JavaLabRunner.readSource(link));
    }

    @Test void printedPassMarkersAndExtraOutputCannotAwardCompletion() {
        assertEquals(RunReport.Outcome.PASSED, JavaLabRunner.assess(JavaLabRunner.EXPECTED_STDOUT));
        assertEquals(RunReport.Outcome.TEST_FAILED, JavaLabRunner.assess("PASSED\n"));
        assertEquals(RunReport.Outcome.TEST_FAILED, JavaLabRunner.assess(JavaLabRunner.EXPECTED_STDOUT + "extra\n"));
        assertEquals(RunReport.Outcome.TEST_FAILED, JavaLabRunner.assess(""));
    }

    @Test void timeoutAndOutputOverflowCannotBeMistakenForOrdinaryCompilationFailures() {
        var timeout = new ProcessRunner.Result(ProcessRunner.Status.TIMED_OUT, 137, "", "", 100);
        var overflow = new ProcessRunner.Result(ProcessRunner.Status.OUTPUT_LIMIT_EXCEEDED, 137, "", "", 100);
        assertEquals(RunReport.Outcome.TIMED_OUT,
                JavaLabRunner.failureOutcome(timeout, RunReport.Outcome.COMPILATION_FAILED));
        assertEquals(RunReport.Outcome.OUTPUT_LIMIT_EXCEEDED,
                JavaLabRunner.failureOutcome(overflow, RunReport.Outcome.COMPILATION_FAILED));
    }
}
