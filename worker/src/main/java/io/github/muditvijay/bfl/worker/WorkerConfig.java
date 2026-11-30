package io.github.muditvijay.bfl.worker;

import java.nio.file.Path;
import java.util.Map;

/** Trusted operator settings, never values selected by submitted code. */
public record WorkerConfig(String dockerExecutable, String javaImage, Path stateRoot) {
    public static WorkerConfig load(Map<String, String> environment, Path userHome) {
        String docker = environment.getOrDefault("BFL_DOCKER_BIN", "/usr/bin/docker");
        String image = environment.getOrDefault("BFL_JAVA_IMAGE", "eclipse-temurin:21-jdk-jammy");
        Path root = Path.of(environment.getOrDefault("BFL_STATE_ROOT",
                userHome.resolve(".local/share/bfl-worker").toString()));

        if (docker.isBlank() || !Path.of(docker).isAbsolute()) {
            throw new IllegalArgumentException("BFL_DOCKER_BIN must be an absolute executable path");
        }
        if (!image.matches("[A-Za-z0-9][A-Za-z0-9._/:@-]{0,199}")) {
            throw new IllegalArgumentException("BFL_JAVA_IMAGE must be an approved image reference");
        }
        if (!root.isAbsolute() || root.toString().contains(",")) {
            throw new IllegalArgumentException("BFL_STATE_ROOT must be an absolute path without commas");
        }
        return new WorkerConfig(docker, image, root.normalize());
    }
}
