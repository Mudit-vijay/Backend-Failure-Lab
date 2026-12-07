package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AttemptStoreTest {
    @TempDir Path directory;
    private WorkerConfig config() { return new WorkerConfig("/usr/bin/docker", "eclipse-temurin:21-jdk-jammy", directory.resolve("state")); }
    private AttemptJournal begin(AttemptStore store) throws IOException {
        return store.begin(UUID.randomUUID(), "hello", "hello-java-v1", "a".repeat(64), "b".repeat(64),
                "c".repeat(64), "sha256:" + "d".repeat(64));
    }
    private DockerClient absentDocker() throws IOException {
        Path executable = directory.resolve("docker-absent");
        Files.writeString(executable, "#!/bin/sh\nexit 0\n");
        Files.setPosixFilePermissions(executable, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        return new DockerClient(executable.toString());
    }

    @Test void intentAndIdentitySurviveReopeningState() throws Exception {
        AttemptJournal original;
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); original = begin(store);
            store.intent(original.attemptId(), "bfl-local-" + original.attemptId(), "local-java-worker");
            assertFalse(Files.exists(store.workspace(original.attemptId())));
        }
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); var loaded = store.read(original.attemptId());
            assertEquals(original.stateId(), loaded.stateId());
            assertEquals(2, loaded.revision());
            assertNull(loaded.containers().getFirst().containerId());
        }
    }

    @Test void completedReportIsImmutableAndAckRequiresExactDigest() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); var journal = begin(store); UUID id = journal.attemptId();
            store.saveAssessment(id, Map.of("outcome", "PASSED", "tests", List.of()));
            store.finish(id);
            byte[] expected = store.verifiedResult(id);
            String digest = store.read(id).resultSha256();
            assertThrows(IOException.class, () -> store.acknowledge(id, "0".repeat(64)));
            assertThrows(IOException.class, () -> store.saveAssessment(id, Map.of("outcome", "TEST_FAILED")));
            store.acknowledge(id, digest); store.acknowledge(id, digest);
            assertEquals(AttemptJournal.Delivery.ACKNOWLEDGED, store.read(id).delivery());
            assertArrayEquals(expected, store.verifiedResult(id));
        }
    }

    @Test void interruptedAttemptRecoversWithoutRerunningSourceAndIsIdempotent() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); var journal = begin(store); UUID id = journal.attemptId();
            Files.createDirectory(store.workspace(id));
            Files.writeString(store.workspace(id).resolve("Main.java"), "uncompiled source");
            assertEquals(1, WorkerRecovery.recover(state, store, absentDocker()));
            var report = StateCodec.decode(store.verifiedResult(id));
            assertTrue(report.toString().contains("INTERRUPTED"));
            assertEquals("SUCCEEDED", report.get("localCleanup"));
            assertFalse(Files.exists(store.workspace(id)));
            assertEquals(0, WorkerRecovery.recover(state, store, absentDocker()));
        }
    }

    @Test void savedAssessmentSurvivesCrashBeforeCleanup() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            Files.createDirectory(store.workspace(id));
            store.saveAssessment(id, Map.of("outcome", "TEST_FAILED", "diagnostics", "original report"));
            WorkerRecovery.recover(state, store, absentDocker());
            assertTrue(new String(store.verifiedResult(id), StandardCharsets.UTF_8).contains("original report"));
            assertEquals(AttemptJournal.Delivery.PENDING, store.read(id).delivery());
        }
    }

    @Test void finalReportWrittenBeforeJournalCheckpointIsReconciledByExactBytes() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            store.saveAssessment(id, Map.of("outcome", "PASSED"));
            Path journal = state.root().resolve("journals/" + id + ".yaml");
            byte[] before = Files.readAllBytes(journal);
            store.finish(id);
            byte[] report = store.verifiedResult(id);
            DurableFiles.write(journal, before, true); // Crash window: outbox rename completed, journal rename did not.
            WorkerRecovery.recover(state, store, absentDocker());
            assertArrayEquals(report, store.verifiedResult(id));
        }
    }

    @Test void corruptedReportOrJournalBlocksFurtherWorkAndRetainsEvidence() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            store.saveAssessment(id, Map.of("outcome", "PASSED")); store.finish(id);
            Files.writeString(store.resultPath(id), "corrupt bytes");
            assertThrows(IOException.class, () -> WorkerRecovery.recover(state, store, absentDocker()));
            assertTrue(Files.exists(state.root().resolve("QUARANTINED")));
            assertEquals("corrupt bytes", Files.readString(store.resultPath(id)));
        }
    }

    @Test void journalCannotRedirectWorkspaceCleanupOutsideState() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            Path journal = state.root().resolve("journals/" + id + ".yaml");
            String modified = Files.readString(journal).replace("work-" + id, "../../outside");
            Files.writeString(journal, modified);
            assertThrows(IOException.class, () -> WorkerRecovery.recover(state, store, absentDocker()));
        }
    }

    @Test void foreignOrLegacyWorkspaceIsNotDeleted() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state);
            Path legacy = Files.createDirectory(state.root().resolve("attempt-untracked"));
            assertThrows(IOException.class, () -> WorkerRecovery.recover(state, store, absentDocker()));
            assertTrue(Files.isDirectory(legacy));
        }
    }

    @Test void symlinkWithinOwnedWorkspaceIsUnlinkedWithoutFollowingItsTarget() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            Files.createDirectory(store.workspace(id));
            Path outside = directory.resolve("outside"); Files.writeString(outside, "keep");
            Files.createSymbolicLink(store.workspace(id).resolve("link"), outside);
            WorkerRecovery.recover(state, store, absentDocker());
            assertEquals("keep", Files.readString(outside));
        }
    }

    @Test void interruptedAtomicWriteDoesNotReplaceTheLastCommittedJournal() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            Files.writeString(state.root().resolve("journals/.write-fixture.tmp"), "partial document");
            assertEquals(1, store.read(id).revision());
            WorkerRecovery.recover(state, store, absentDocker());
            assertEquals(AttemptJournal.Phase.COMPLETE, store.read(id).phase());
        }
    }

    @Test void schemaMismatchIsRejectedInsteadOfGuessed() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            Path journal = state.root().resolve("journals/" + id + ".yaml");
            Files.writeString(journal, Files.readString(journal).replace("schemaVersion: 1", "schemaVersion: 99"));
            assertThrows(IOException.class, () -> store.read(id));
        }
    }

    @Test void digestCheckPreventsForgedAcknowledgementAfterTampering() throws Exception {
        try (var state = WorkerState.open(config())) {
            var store = new AttemptStore(state); UUID id = begin(store).attemptId();
            store.saveAssessment(id, Map.of("outcome", "TEST_FAILED")); store.finish(id);
            String digest = store.read(id).resultSha256();
            Files.writeString(store.resultPath(id), "forged report");
            assertThrows(IOException.class, () -> store.acknowledge(id, digest));
            assertEquals(AttemptJournal.Delivery.PENDING, store.read(id).delivery());
        }
    }
}
