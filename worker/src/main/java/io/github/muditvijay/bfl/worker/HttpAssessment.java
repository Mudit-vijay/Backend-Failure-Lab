package io.github.muditvijay.bfl.worker;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Verdicts are computed by the host from complete, bounded observations emitted by the trusted probe. */
public final class HttpAssessment {
    private HttpAssessment() { }

    record Observation(int status, String body) { }

    public static List<ProjectReport.TestResult> assess(String transport) {
        Map<String, Observation> observations = parse(transport);
        Observation created = observations.get("create");
        Observation replay = observations.get("replay");
        Observation independent = observations.get("independent");
        Observation afterConflict = observations.get("after_conflict");
        boolean create = successfulOrder(created);
        boolean retry = create && successfulOrder(replay) && created.body().equals(replay.body());
        boolean preserved = create && successfulOrder(afterConflict) && created.body().equals(afterConflict.body());
        boolean conflict = observations.get("conflict").status() == 409 && preserved;
        boolean otherKey = create && successfulOrder(independent) && !created.body().equals(independent.body());
        String concurrentId = observations.get("concurrent_0").body();
        boolean concurrency = count(observations.get("count_before")) == 2
                && count(observations.get("count_after")) == 3;
        for (int i = 0; i < 16; i++) {
            Observation value = observations.get("concurrent_" + i);
            concurrency &= successfulOrder(value) && value.body().equals(concurrentId);
        }
        boolean invalid = count(observations.get("count_final")) == count(observations.get("count_after"))
                && count(observations.get("count_final")) >= 0;
        for (String name : List.of("invalid_missing", "invalid_blank", "invalid_item", "invalid_quantity")) {
            invalid &= observations.get(name).status() == 400;
        }
        return List.of(test("create_order", create), test("replay_same_key", retry),
                test("conflict_without_mutation", conflict), test("original_after_conflict", preserved),
                test("independent_keys", otherKey), test("concurrent_retries", concurrency),
                test("invalid_input_no_write", invalid));
    }

    private static ProjectReport.TestResult test(String name, boolean passed) {
        return new ProjectReport.TestResult(name, passed, passed ? "Requirement satisfied" : "Observed behavior violates the lab contract");
    }

    static Map<String, Observation> parse(String text) {
        Set<String> expected = new HashSet<>(List.of("create", "replay", "conflict", "after_conflict", "independent",
                "count_before", "count_after", "count_final", "invalid_missing", "invalid_blank", "invalid_item", "invalid_quantity"));
        for (int i = 0; i < 16; i++) expected.add("concurrent_" + i);
        var observations = new HashMap<String, Observation>();
        boolean ready = false;
        for (String line : text.split("\n")) {
            if (line.equals("BFL_READY") && !ready && observations.isEmpty()) { ready = true; continue; }
            String[] fields = line.split("\t", -1);
            if (!ready || fields.length != 4 || !fields[0].equals("OBS") || !expected.contains(fields[1])
                    || observations.containsKey(fields[1])) {
                throw new IllegalArgumentException("Invalid, duplicate or unexpected probe observation");
            }
            int status = Integer.parseInt(fields[2]);
            byte[] body = Base64.getDecoder().decode(fields[3]);
            if (status < 100 || status > 599 || body.length > 4096) {
                throw new IllegalArgumentException("Probe observation exceeds limits");
            }
            observations.put(fields[1], new Observation(status, new String(body, StandardCharsets.UTF_8)));
        }
        if (!ready || !observations.keySet().equals(expected)) {
            throw new IllegalArgumentException("Incomplete assessment; no pass may be awarded");
        }
        return observations;
    }

    private static boolean successfulOrder(Observation value) {
        return value.status() == 200 && value.body().matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");
    }

    private static int count(Observation value) {
        if (value.status() != 200 || !value.body().matches("[0-9]{1,6}")) return -1;
        return Integer.parseInt(value.body());
    }
}
