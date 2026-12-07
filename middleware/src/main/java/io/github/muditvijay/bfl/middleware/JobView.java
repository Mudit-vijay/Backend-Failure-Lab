package io.github.muditvijay.bfl.middleware;

import java.time.Instant;
import java.util.UUID;

public record JobView(UUID id, String labVersionId, String status, String submissionFingerprint,
                      String expectedSourceSha256, Instant createdAt, Instant expiresAt) { }
