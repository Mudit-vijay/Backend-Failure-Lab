package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static io.github.muditvijay.bfl.worker.RunReport.Outcome;

/** Local multi-file execution. Both containers are owned by one attempt; only the host awards passes. */
public final class ProjectLabRunner {
    private final WorkerConfig config;
    private final DockerClient docker;
    private final String image;

    public ProjectLabRunner(WorkerConfig config, String image) {
        if (!image.matches("[A-Za-z0-9][A-Za-z0-9._/:@-]{0,199}")) {
            throw new IllegalArgumentException("BFL_PROJECT_IMAGE must be an approved image reference");
        }
        this.config = config;
        this.docker = new DockerClient(config.dockerExecutable());
        this.image = image;
    }

    public ProjectReport run(Path labRoot, Path changes) throws IOException, InterruptedException {
        LabDefinition lab = LabDefinition.load(labRoot);
        try (WorkerState state = WorkerState.open(config, true)) {
            AttemptStore store = new AttemptStore(state);
            WorkerRecovery.recover(state, store, docker);
            String pinnedImage = approvedImage(lab);
            UUID attempt = UUID.randomUUID();
            var replacements = LabDefinition.readTree(changes, lab.limits().maxFileBytes(), lab.limits().maxSubmissionBytes());
            var assembled = ProjectWorkspace.assemble(lab, replacements);
            store.begin(attempt, "project", lab.id(), lab.baseSha256(), lab.configurationSha256(),
                    LabDefinition.fingerprint(assembled), pinnedImage);
            ProjectWorkspace workspace;
            try {
                workspace = ProjectWorkspace.prepare(assembled, replacements.size(), state.root(), attempt);
            } catch (IOException | RuntimeException e) {
                WorkerRecovery.cleanup(state, store, docker, attempt);
                store.finish(attempt);
                throw e;
            }
            return execute(lab, workspace, state, store, attempt, pinnedImage);
        }
    }

    private String approvedImage(LabDefinition lab) throws IOException, InterruptedException {
        var result = docker.command(Duration.ofSeconds(10), "image", "inspect", "--format",
                "{{.Id}}|{{index .Config.Labels \"bfl.lab\"}}|{{index .Config.Labels \"bfl.base-sha256\"}}|{{index .Config.Labels \"bfl.sdk-schema\"}}", image);
        DockerClient.requireSuccess(result, "Project SDK unavailable; build it explicitly before running");
        String[] identity = result.stdout().strip().split("\\|", -1);
        if (identity.length != 4 || !identity[0].matches("sha256:[a-f0-9]{64}")
                || !identity[1].equals(lab.id()) || !identity[2].equals(lab.baseSha256()) || !identity[3].equals("1")) {
            throw new IOException("Project SDK does not match the pinned lab base and schema");
        }
        // Pin the resolved image ID for both containers, even if an operator moves the tag mid-run.
        return identity[0];
    }

    private ProjectReport execute(LabDefinition lab, ProjectWorkspace workspace, WorkerState state,
                                  AttemptStore store, UUID attempt, String pinnedImage) throws IOException, InterruptedException {
        String application = "bfl-project-" + attempt;
        String probe = "bfl-probe-" + attempt;
        boolean applicationStarted = false;
        boolean cleanupSucceeded = true;
        boolean interrupted = false;
        Outcome outcome = Outcome.INFRA_ERROR;
        String compiler = "";
        String applicationLog = "";
        String message = "";
        List<ProjectReport.TestResult> tests = List.of();

        try {
            store.intent(attempt, application, "local-project-worker");
            String applicationId = createApplication(application, attempt, workspace.path(), state.user(), pinnedImage, store.stateId());
            store.created(attempt, application, applicationId);
            store.phase(attempt, AttemptJournal.Phase.BUILDING);
            DockerClient.requireSuccess(docker.command(Duration.ofSeconds(10), "start", application), "Cannot start build container");
            applicationStarted = true;
            var build = docker.command(Duration.ofSeconds(120), "exec", application, "/opt/bfl/build.sh");
            compiler = build.stdout() + build.stderr();
            if (!build.succeeded()) {
                outcome = buildOutcome(build);
                message = outcome == Outcome.INFRA_ERROR ? "Fixed offline build tooling failed; inspect compiler diagnostics" : "Project build did not succeed";
            } else {
                store.phase(attempt, AttemptJournal.Phase.RUNNING);
                DockerClient.requireSuccess(docker.command(Duration.ofSeconds(10), "exec", "--detach", application,
                        "/opt/bfl/start.sh"), "Cannot launch the application");
                store.intent(attempt, probe, "local-project-worker");
                String probeId = createProbe(probe, application, attempt, pinnedImage, store.stateId());
                store.created(attempt, probe, probeId);
                store.phase(attempt, AttemptJournal.Phase.ASSESSING);
                var transport = docker.command(Duration.ofSeconds(65), "start", "--attach", probe);
                if (transport.succeeded()) {
                    try {
                        tests = HttpAssessment.assess(transport.stdout());
                        outcome = tests.stream().allMatch(ProjectReport.TestResult::passed) ? Outcome.PASSED : Outcome.TEST_FAILED;
                    } catch (IllegalArgumentException e) {
                        outcome = Outcome.INFRA_ERROR;
                        message = "Trusted assessment observations were incomplete or invalid";
                    }
                } else if (transport.status() == ProcessRunner.Status.EXITED && transport.exitCode() == 2
                        && transport.stdout().strip().equals("NOT_READY")) {
                    outcome = Outcome.STARTUP_FAILED;
                    message = "Application did not become ready within 40 seconds";
                } else {
                    outcome = JavaLabRunner.failureOutcome(transport, Outcome.RUNTIME_ERROR);
                    message = "Assessment transport did not finish: " + transport.stderr();
                }
            }
            if (applicationStarted) {
                var logs = docker.command(Duration.ofSeconds(5), "exec", application, "tail", "-c", "16384", "/tmp/application.log");
                if (logs.succeeded()) applicationLog = logs.stdout();
            }
        } catch (IOException e) {
            outcome = Outcome.INFRA_ERROR;
            message = e.getMessage();
        } catch (InterruptedException e) {
            interrupted = true;
            outcome = Outcome.INTERRUPTED;
            message = "Project execution interrupted; cleanup attempted";
        } finally {
            try {
                store.saveAssessment(attempt, StateCodec.report(new ProjectReport(attempt, lab.id(), lab.baseSha256(),
                        lab.configurationSha256(), workspace.sourceSha256(), workspace.changedFiles(), outcome,
                        compiler, applicationLog, tests, false, message)));
            } finally {
                try { WorkerRecovery.cleanup(state, store, docker, attempt); }
                catch (IOException e) { cleanupSucceeded = false; outcome = Outcome.INFRA_ERROR; message = e.getMessage(); }
                catch (InterruptedException e) { cleanupSucceeded = false; interrupted = true; }
            }
        }
        if (cleanupSucceeded) store.finish(attempt);
        if (interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException(message);
        }
        return new ProjectReport(attempt, lab.id(), lab.baseSha256(), lab.configurationSha256(), workspace.sourceSha256(), workspace.changedFiles(),
                outcome, compiler, applicationLog, tests, cleanupSucceeded, message);
    }

    static Outcome buildOutcome(ProcessRunner.Result result) {
        if (result.status() != ProcessRunner.Status.EXITED) {
            return JavaLabRunner.failureOutcome(result, Outcome.INFRA_ERROR);
        }
        // A missing dependency/plugin is infrastructure failure, not a learner syntax error.
        if ((result.stdout() + result.stderr()).contains("[ERROR] COMPILATION ERROR")) {
            return Outcome.COMPILATION_FAILED;
        }
        return Outcome.INFRA_ERROR;
    }

    private String createApplication(String name, UUID attempt, Path workspace, String user, String pinnedImage, UUID stateId)
            throws IOException, InterruptedException {
        var arguments = restrictedCreate(name, attempt, "none", user, "768m", "256", "256m");
        arguments.addAll(1, List.of("--label", "bfl.state=" + stateId));
        arguments.addAll(List.of("--mount", "type=bind,src=" + workspace + ",dst=/work,readonly",
                pinnedImage, "sleep", "300"));
        var result = docker.command(Duration.ofSeconds(20), arguments.toArray(String[]::new));
        DockerClient.requireSuccess(result, "Cannot create project container");
        return result.stdout().strip();
    }

    private String createProbe(String name, String application, UUID attempt, String pinnedImage, UUID stateId)
            throws IOException, InterruptedException {
        var arguments = restrictedCreate(name, attempt, "container:" + application, "10001:10001", "192m", "128", "32m");
        arguments.addAll(1, List.of("--label", "bfl.state=" + stateId));
        arguments.addAll(List.of(pinnedImage, "java", "-Xmx96m", "-XX:ActiveProcessorCount=1",
                "-cp", "/opt/bfl/probe", "Probe"));
        var result = docker.command(Duration.ofSeconds(20), arguments.toArray(String[]::new));
        DockerClient.requireSuccess(result, "Cannot create assessment probe container");
        return result.stdout().strip();
    }

    private static ArrayList<String> restrictedCreate(String name, UUID attempt, String network, String user,
                                                       String memory, String pids, String temporarySize) {
        return new ArrayList<>(List.of("create", "--pull=never", "--name", name,
                "--label", "bfl.component=local-project-worker", "--label", "bfl.attempt=" + attempt,
                "--network", network, "--cpus", "2", "--memory", memory, "--memory-swap", memory,
                "--pids-limit", pids, "--cap-drop", "ALL", "--security-opt", "no-new-privileges=true",
                "--read-only", "--user", user, "--tmpfs", "/tmp:rw,nosuid,nodev,size=" + temporarySize + ",mode=1777"));
    }
}
