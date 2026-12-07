package io.github.muditvijay.bfl.middleware;

import java.util.List;

public record Submission(String labVersionId, String configurationSha256, List<Replacement> files) {
    public record Replacement(String path, String content) { }
}
