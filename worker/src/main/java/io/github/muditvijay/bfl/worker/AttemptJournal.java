package io.github.muditvijay.bfl.worker;

import java.util.List;
import java.util.UUID;

/** Persisted immutable identity plus revisioned checkpoints. No source text or API credentials. */
public record AttemptJournal(int schemaVersion, long revision, UUID attemptId, UUID stateId, String profile,
                             String labId, String baseSha256, String configurationSha256, String sourceSha256,
                             String imageId, String workspace, Phase phase, List<Resource> containers,
                             String assessmentSha256, String resultSha256, Delivery delivery) {
    public enum Phase { PREPARING, BUILDING, RUNNING, ASSESSING, CLEANING, COMPLETE }
    public enum Delivery { NONE, PENDING, ACKNOWLEDGED }
    public record Resource(String name, String component, String containerId) { }

    public AttemptJournal {
        containers = List.copyOf(containers);
    }

    AttemptJournal checkpoint(Phase nextPhase, List<Resource> resources, String assessment,
                              String result, Delivery nextDelivery) {
        return new AttemptJournal(1, revision + 1, attemptId, stateId, profile, labId, baseSha256,
                configurationSha256, sourceSha256, imageId, workspace, nextPhase, resources,
                assessment, result, nextDelivery);
    }
}
