package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.UUID;

/** Reconcile persisted ownership before new execution. Never recompile or rerun submitted source. */
public final class WorkerRecovery {
    private WorkerRecovery() { }

    public static int recover(WorkerState state, AttemptStore store, DockerClient docker) throws IOException, InterruptedException {
        int recovered = 0;
        try {
            var journals = store.list();
            store.checkOrphans(journals);
            for (var journal : journals) {
                if (journal.phase() == AttemptJournal.Phase.COMPLETE) {
                    store.verifiedResult(journal.attemptId());
                    if (Files.exists(store.workspace(journal.attemptId()), LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Finalized attempt unexpectedly has a workspace");
                    }
                    continue;
                }
                cleanup(state, store, docker, journal.attemptId());
                store.finish(journal.attemptId());
                recovered++;
            }
            state.clearRecoveryQuarantine();
            return recovered;
        } catch (IOException | RuntimeException e) {
            state.quarantine("RECOVERY_REQUIRED: inspect durable state; " + e.getClass().getSimpleName());
            throw new IOException("Recovery incomplete; worker quarantined and evidence retained", e);
        }
    }

    static void cleanup(WorkerState state, AttemptStore store, DockerClient docker, UUID id)
            throws IOException, InterruptedException {
        try {
            store.phase(id, AttemptJournal.Phase.CLEANING);
            var journal = store.read(id);
            IOException failure = null;
            // Intents are ordered application then probe. Remove probe first.
            for (int i = journal.containers().size() - 1; i >= 0; i--) {
                try { docker.removeTracked(journal.containers().get(i), id, store.stateId()); }
                catch (IOException e) { if (failure == null) failure = e; else failure.addSuppressed(e); }
            }
            if (failure != null) throw failure;
            Path workspace = store.workspace(id);
            if (Files.exists(workspace, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(workspace, LinkOption.NOFOLLOW_LINKS) || !workspace.toRealPath().equals(workspace)) {
                    throw new IOException("Workspace identity is unsafe; no removal performed");
                }
                // Files.walk never follows interior symlinks; unlink them without touching their targets.
                try (var paths = Files.walk(workspace)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
                DurableFiles.forceDirectory(state.root());
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            state.quarantine("RECOVERY_REQUIRED: local cleanup unconfirmed for " + id);
            throw e;
        }
    }
}
