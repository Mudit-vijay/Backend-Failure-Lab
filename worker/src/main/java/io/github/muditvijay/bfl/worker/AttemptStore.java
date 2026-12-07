package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static io.github.muditvijay.bfl.worker.AttemptJournal.*;

/** Access only while WorkerState's OS lock is held. Atomic checkpoint files are the authority, not filenames alone. */
public final class AttemptStore {
    private final WorkerState state;
    private final UUID stateId;
    private final Path journals;
    private final Path assessments;
    private final Path outbox;

    AttemptStore(WorkerState state) throws IOException {
        this.state = state;
        journals = state.root().resolve("journals"); assessments = state.root().resolve("assessments");
        outbox = state.root().resolve("outbox");
        Path identity = state.root().resolve("state-id");
        if (!Files.exists(identity, LinkOption.NOFOLLOW_LINKS)) {
            // Never assign a new identity to pre-existing durable evidence after identity loss.
            for (Path path : List.of(journals, assessments, outbox)) {
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("State identity missing beside recovery evidence");
            }
            DurableFiles.write(identity, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8), false);
        }
        try { stateId = UUID.fromString(new String(DurableFiles.read(identity, 64), StandardCharsets.UTF_8)); }
        catch (IllegalArgumentException e) { throw new IOException("Invalid worker state identity", e); }
        for (Path directory : List.of(journals, assessments, outbox)) DurableFiles.directory(directory);
    }

    public UUID stateId() { return stateId; }

    public AttemptJournal begin(UUID id, String profile, String labId, String base, String configuration,
                                String source, String image) throws IOException {
        if (Files.getFileStore(state.root()).getUsableSpace() < 16L * 1024 * 1024) {
            throw new IOException("Insufficient free state storage; retain recovery evidence and free space before new execution");
        }
        var journal = new AttemptJournal(1, 1, id, stateId, profile, labId, base, configuration, source, image,
                "work-" + id, Phase.PREPARING, List.of(), null, null, Delivery.NONE);
        validate(journal);
        write(journal, false);
        return journal;
    }

    public AttemptJournal read(UUID id) throws IOException {
        try {
        AttemptJournal journal = StateCodec.journal(StateCodec.decode(DurableFiles.read(journalPath(id), StateCodec.LIMIT)));
        if (!journal.attemptId().equals(id)) throw new IOException("Journal filename/identity mismatch");
        validate(journal);
        return journal;
        } catch (RuntimeException e) { throw new IOException("Malformed journal identity or fields", e); }
    }

    public List<AttemptJournal> list() throws IOException {
        var entries = new ArrayList<AttemptJournal>();
        try (var paths = Files.list(journals)) {
            for (Path path : paths.sorted().toList()) {
                String name = path.getFileName().toString();
                if (isTemporary(path)) continue;
                try {
                    if (!name.endsWith(".yaml")) throw new IllegalArgumentException();
                    entries.add(read(UUID.fromString(name.substring(0, name.length() - 5))));
                } catch (IllegalArgumentException e) { throw new IOException("Unexpected journal entry", e); }
            }
        }
        return List.copyOf(entries);
    }

    private void update(AttemptJournal previous, AttemptJournal next) throws IOException {
        if (!read(previous.attemptId()).equals(previous) || next.revision() != previous.revision() + 1) {
            throw new IOException("Stale journal revision");
        }
        validate(next);
        // Checkpoint callers may change progress, never the attempt's immutable attribution.
        if (!previous.attemptId().equals(next.attemptId()) || !previous.stateId().equals(next.stateId())
                || !previous.profile().equals(next.profile()) || !previous.labId().equals(next.labId())
                || !previous.baseSha256().equals(next.baseSha256())
                || !previous.configurationSha256().equals(next.configurationSha256())
                || !previous.sourceSha256().equals(next.sourceSha256()) || !previous.imageId().equals(next.imageId())
                || !previous.workspace().equals(next.workspace())) throw new IOException("Attempt attribution cannot change");
        write(next, true);
    }

    public void phase(UUID id, Phase phase) throws IOException {
        var journal = read(id);
        if (journal.phase() == Phase.COMPLETE) throw new IOException("Cannot restart a completed attempt");
        update(journal, journal.checkpoint(phase, journal.containers(), journal.assessmentSha256(), journal.resultSha256(), journal.delivery()));
    }

    public void intent(UUID id, String name, String component) throws IOException {
        var journal = read(id);
        if (journal.phase() == Phase.COMPLETE || journal.containers().stream().anyMatch(resource -> resource.name().equals(name))) {
            throw new IOException("Duplicate or terminal resource intent");
        }
        var resources = new ArrayList<>(journal.containers());
        resources.add(new Resource(name, component, null));
        update(journal, journal.checkpoint(journal.phase(), resources, journal.assessmentSha256(), null, Delivery.NONE));
    }

    public void created(UUID id, String name, String containerId) throws IOException {
        if (!containerId.matches("[a-f0-9]{64}")) throw new IOException("Invalid Docker container ID");
        var journal = read(id);
        var resources = new ArrayList<Resource>();
        boolean found = false;
        for (var resource : journal.containers()) {
            if (resource.name().equals(name)) {
                if (resource.containerId() != null) throw new IOException("Container ID is immutable");
                resources.add(new Resource(name, resource.component(), containerId)); found = true;
            } else resources.add(resource);
        }
        if (!found) throw new IOException("Container was not intended before creation");
        update(journal, journal.checkpoint(journal.phase(), resources, journal.assessmentSha256(), null, Delivery.NONE));
    }

    public void saveAssessment(UUID id, Map<String, Object> report) throws IOException {
        var journal = read(id);
        if (journal.phase() == Phase.COMPLETE || journal.assessmentSha256() != null) throw new IOException("Assessment is immutable");
        byte[] bytes = StateCodec.encode(envelope(journal, report, false));
        immutable(assessmentPath(id), bytes);
        update(journal, journal.checkpoint(Phase.CLEANING, journal.containers(), DurableFiles.sha256(bytes), null, Delivery.NONE));
    }

    private Map<String, Object> envelope(AttemptJournal journal, Map<String, Object> report, boolean cleaned) {
        var value = new LinkedHashMap<String, Object>();
        value.put("schemaVersion", 1); value.put("attemptId", journal.attemptId().toString());
        value.put("stateId", stateId.toString()); value.put("profile", journal.profile()); value.put("labId", journal.labId());
        value.put("baseSha256", journal.baseSha256()); value.put("configurationSha256", journal.configurationSha256());
        value.put("sourceSha256", journal.sourceSha256()); value.put("imageId", journal.imageId());
        value.put("localCleanup", cleaned ? "SUCCEEDED" : "NOT_CONFIRMED"); value.put("assessment", report);
        return value;
    }

    public void finish(UUID id) throws IOException {
        var journal = read(id);
        if (journal.phase() == Phase.COMPLETE) { verifiedResult(id); return; }
        if (journal.phase() != Phase.CLEANING || Files.exists(workspace(id), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Report finalization requires cleanup checkpoint and absent workspace");
        }
        Map<String, Object> value;
        if (journal.assessmentSha256() != null) {
            byte[] bytes = verified(assessmentPath(id), journal.assessmentSha256());
            value = StateCodec.decode(bytes);
            validateEnvelope(journal, value);
        } else {
            var assessment = new LinkedHashMap<String, Object>();
            assessment.put("outcome", "INTERRUPTED"); assessment.put("message", "Execution interrupted before a durable assessment; source was not rerun");
            assessment.put("tests", List.of());
            value = envelope(journal, assessment, false);
        }
        value.put("localCleanup", "SUCCEEDED");
        byte[] report = StateCodec.encode(value);
        immutable(resultPath(id), report);
        update(journal, journal.checkpoint(Phase.COMPLETE, journal.containers(), journal.assessmentSha256(),
                DurableFiles.sha256(report), Delivery.PENDING));
    }

    public byte[] verifiedResult(UUID id) throws IOException {
        var journal = read(id);
        if (journal.phase() != Phase.COMPLETE || journal.resultSha256() == null) throw new IOException("Attempt has no finalized report");
        byte[] bytes = verified(resultPath(id), journal.resultSha256());
        validateEnvelope(journal, StateCodec.decode(bytes));
        return bytes;
    }

    public void acknowledge(UUID id, String digest) throws IOException {
        var journal = read(id);
        verifiedResult(id);
        if (!journal.resultSha256().equals(digest)) throw new IOException("Acknowledgement digest mismatch");
        if (journal.delivery() == Delivery.ACKNOWLEDGED) return;
        update(journal, journal.checkpoint(Phase.COMPLETE, journal.containers(), journal.assessmentSha256(),
                digest, Delivery.ACKNOWLEDGED));
    }

    public Path workspace(UUID id) throws IOException { return state.root().resolve(read(id).workspace()); }
    public Path resultPath(UUID id) { return outbox.resolve(id + ".yaml"); }
    private Path assessmentPath(UUID id) { return assessments.resolve(id + ".yaml"); }
    private Path journalPath(UUID id) { return journals.resolve(id + ".yaml"); }

    private void write(AttemptJournal journal, boolean replace) throws IOException {
        DurableFiles.write(journalPath(journal.attemptId()), StateCodec.encode(StateCodec.journal(journal)), replace);
    }

    private static void immutable(Path path, byte[] bytes) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Arrays.equals(DurableFiles.read(path, StateCodec.LIMIT), bytes)) throw new IOException("Conflicting immutable report bytes");
            DurableFiles.forceDirectory(path.getParent());
        } else DurableFiles.write(path, bytes, false);
    }

    private static byte[] verified(Path path, String digest) throws IOException {
        byte[] bytes = DurableFiles.read(path, StateCodec.LIMIT);
        if (!DurableFiles.sha256(bytes).equals(digest)) throw new IOException("Report digest mismatch");
        return bytes;
    }

    private void validateEnvelope(AttemptJournal journal, Map<String, Object> value) throws IOException {
        for (var entry : Map.of("attemptId", journal.attemptId().toString(), "stateId", stateId.toString(),
                "profile", journal.profile(), "labId", journal.labId(), "baseSha256", journal.baseSha256(),
                "configurationSha256", journal.configurationSha256(), "sourceSha256", journal.sourceSha256(), "imageId", journal.imageId()).entrySet()) {
            if (!entry.getValue().equals(value.get(entry.getKey()))) throw new IOException("Report attribution mismatch");
        }
    }

    private void validate(AttemptJournal journal) throws IOException {
        if (journal.schemaVersion() != 1 || journal.revision() < 1 || !stateId.equals(journal.stateId())
                || !Set.of("hello", "project").contains(journal.profile()) || journal.labId() == null
                || !journal.labId().matches("[a-z0-9-]{1,80}") || !journal.workspace().equals("work-" + journal.attemptId())
                || !journal.imageId().matches("sha256:[a-f0-9]{64}")) throw new IOException("Invalid journal identity/schema");
        for (String digest : List.of(journal.baseSha256(), journal.configurationSha256(), journal.sourceSha256())) {
            if (!digest.matches("[a-f0-9]{64}")) throw new IOException("Invalid journal fingerprint");
        }
        for (String digest : new String[]{journal.assessmentSha256(), journal.resultSha256()}) {
            if (digest != null && !digest.matches("[a-f0-9]{64}")) throw new IOException("Invalid report fingerprint");
        }
        var names = new HashSet<String>();
        for (var resource : journal.containers()) {
            String prefix = journal.profile().equals("hello") ? "bfl-local-" : "bfl-project-";
            boolean nameValid = resource.name().equals(prefix + journal.attemptId())
                    || journal.profile().equals("project") && resource.name().equals("bfl-probe-" + journal.attemptId());
            String component = journal.profile().equals("hello") ? "local-java-worker" : "local-project-worker";
            if (!nameValid || !names.add(resource.name()) || !component.equals(resource.component())
                    || resource.containerId() != null && !resource.containerId().matches("[a-f0-9]{64}")) {
                throw new IOException("Invalid persisted resource ownership");
            }
        }
        if (journal.containers().size() > (journal.profile().equals("hello") ? 1 : 2)) throw new IOException("Too many resources");
        if ((journal.phase() == Phase.COMPLETE) != (journal.resultSha256() != null)
                || (journal.phase() == Phase.COMPLETE) != (journal.delivery() != Delivery.NONE)) {
            throw new IOException("Inconsistent report/delivery checkpoint");
        }
    }

    static boolean isTemporary(Path path) throws IOException {
        String name = path.getFileName().toString();
        if (!name.startsWith(".write-") || !name.endsWith(".tmp")) return false;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe temporary state entry");
        return true;
    }

    void checkOrphans(List<AttemptJournal> entries) throws IOException {
        Set<String> ids = new HashSet<>();
        for (var entry : entries) ids.add(entry.attemptId().toString());
        for (Path directory : List.of(assessments, outbox)) {
            try (var paths = Files.list(directory)) {
                for (Path path : paths.toList()) {
                    if (isTemporary(path)) continue;
                    String name = path.getFileName().toString();
                    if (!name.endsWith(".yaml") || !ids.contains(name.substring(0, name.length() - 5))) {
                        throw new IOException("Orphan report evidence; inspect before proceeding");
                    }
                }
            }
        }
        try (var paths = Files.list(state.root())) {
            for (Path path : paths.toList()) {
                String name = path.getFileName().toString();
                if (name.startsWith("work-") && ids.contains(name.substring(5))) continue;
                if (name.startsWith("work-") || name.startsWith("project-") || name.startsWith("attempt-")) {
                    throw new IOException("Unjournaled workspace; automatic deletion is forbidden");
                }
            }
        }
    }
}
