# Local Java worker — v1 execution profiles

## Commands

- `help`: print syntax; no Docker or state changes.
- `doctor`: check Docker connectivity and whether the configured image is cached. This is a prerequisite check, not proof of safe anonymous execution.
- `run --source PATH/TO/Main.java`: validate/snapshot source, compile, execute, assess and confirm local cleanup.
- `run-project --lab-root LAB_DIRECTORY --changes REPLACEMENT_DIRECTORY`: assemble the pinned multi-file Spring Boot base with allowed replacements, build offline, launch, assess through a separate trusted probe, and confirm cleanup. See [project profile](../labs/spring-idempotency/v1/README.md).
- `lab-info --lab-root LAB_DIRECTORY`: validate lab.yaml and the base fingerprint, then print machine-readable key=value metadata without Docker or state changes. The SDK builder calls this same parser instead of maintaining a second YAML implementation.

Run from Ubuntu as your ordinary user, not root. Use the repository root as your current directory for the commands in the root README. Build output is worker/target/bfl-worker.jar. SnakeYAML is bundled in the executable JAR; only Java 21 is required at worker runtime. Rebuild the worker before calling the SDK setup script.

## Settings

| Variable | Default | Purpose |
|---|---|---|
| BFL_DOCKER_BIN | /usr/bin/docker | Absolute Linux Docker executable |
| BFL_JAVA_IMAGE | eclipse-temurin:21-jdk-jammy | Trusted, pre-cached SDK image |
| BFL_PROJECT_IMAGE | bfl-project-sdk:1 | Explicitly built, base-bound Spring SDK; resolved to its immutable local ID per run |
| BFL_STATE_ROOT | ~/.local/share/bfl-worker | Private Linux state directory; must be absolute and canonical |

Do not put state on /mnt/c or /mnt/d: use the Linux filesystem for private permissions and container source mounts. Source/project files can stay on D:. Image configuration is an operator setting, never a field accepted from source or a future browser request. Pin an approved digest before distributing a stable lab SDK version.

## Resource controls

Each hello run has a unique container name and attempt label. It gets one CPU, 512 MiB RAM with no extra swap allowance, 128 PIDs, no network, no capabilities, no privilege escalation, a read-only root and source mount, a 64 MiB temporary filesystem, and the caller's non-root UID/GID. The learner container never receives the Docker socket or host configuration.

Compilation has a 20-second command budget; application execution has five seconds. Each command has a combined stdout/stderr capture limit of 64 KiB. Source is limited to 64 KiB of valid UTF-8. The container's primary process exits after 120 seconds as a fallback, but stopped containers still need removal.

The project profile has its own larger limits: two CPUs, 768 MiB RAM, 256 PIDs, a 256 MiB temporary filesystem and 120-second build budget. Its separate probe gets 192 MiB RAM, a 32 MiB temporary filesystem, 128 PIDs and a 65-second command budget including 40-second readiness. Only loopback within the application's otherwise disconnected network namespace is shared; no port is published. lab.yaml selects existing editable Java files and per-file/total replacement limits. The shipped lab currently lists two files at 64 KiB each / 128 KiB total, but this is configuration, not an engine limit. System ceilings are 64 editable paths, 1 MiB per replacement and 4 MiB total. The fixed base/SDK, not the caller, supplies build commands and grading.

The worker holds a local file lock to prevent simultaneous runs sharing its state directory. Cleanup requires matching ownership and a successful Docker query confirming absence. Unconfirmed cleanup writes QUARANTINED and blocks subsequent runs. Investigate the named container/workspace before clearing that marker manually; do not delete it simply to obtain a passing check.

## Outcomes

| Outcome | Exit code |
|---|---|
| PASSED | 0 |
| Invalid CLI/source/config input | 2 |
| TEST_FAILED | 10 |
| COMPILATION_FAILED | 11 |
| RUNTIME_ERROR | 12 |
| TIMED_OUT | 13 |
| OUTPUT_LIMIT_EXCEEDED | 14 |
| STARTUP_FAILED (project application readiness) | 15 |
| INFRA_ERROR / unconfirmed cleanup | 20 |
| Interrupted Java thread | 130 |

The report is human-readable CLI output, not an implemented HTTP/JSON contract. A code failure and an execution-infrastructure failure are different outcomes.

## Limitations

These profiles only run trusted operator-controlled local source. Container restrictions reduce access but do not qualify the host for strangers' code. The fixed Spring Boot lab is supported; arbitrary backend projects, learner-selected dependencies, external databases and browser submissions are not.

Durable journals, saved reports, lease handling and restart recovery are not implemented yet. A forced process kill, OS shutdown or abrupt terminal termination can leave a stopped or running owned container and temporary workspace. Use the printed attempt label/name and exact resource inspection for investigation; never use global Docker prune/stop commands. The next increment adds durable ownership and restart recovery before any remote polling is introduced.
