package io.github.muditvijay.bfl.worker;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

public final class WorkerMain {
    private WorkerMain() { }

    public static void main(String[] args) {
        Thread owner = Thread.currentThread();
        Thread shutdown = Thread.ofPlatform().unstarted(() -> {
            owner.interrupt();
            try { owner.join(90_000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        Runtime.getRuntime().addShutdownHook(shutdown);
        int exit;
        boolean shutdownInProgress = false;
        try { exit = run(args, System.getenv(), System.out, System.err); }
        finally {
            try { Runtime.getRuntime().removeShutdownHook(shutdown); }
            catch (IllegalStateException ignored) { shutdownInProgress = true; }
        }
        // Calling System.exit again during SIGTERM shutdown would block this thread while
        // the shutdown hook waits for it. Return normally so the hook can complete.
        if (!shutdownInProgress) System.exit(exit);
    }

    public static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0 || (args.length == 1 && (args[0].equals("help") || args[0].equals("--help")))) {
                help(out);
                return 0;
            }
            if (java.util.Set.of("recover", "outbox", "report", "ack").contains(args[0])) {
                return stateCommand(args, environment, out);
            }
            boolean doctor = args.length == 1 && args[0].equals("doctor");
            boolean execute = args.length == 3 && args[0].equals("run") && args[1].equals("--source");

            boolean project = args.length == 5 && args[0].equals("run-project")
                    && args[1].equals("--lab-root") && args[3].equals("--changes");
            boolean labInfo = args.length == 3 && args[0].equals("lab-info") && args[1].equals("--lab-root");
            if (!doctor && !execute && !project && !labInfo) {
                throw new IllegalArgumentException("Use doctor, run, run-project or lab-info; see help");
            }
            if (labInfo) {
                var lab = LabDefinition.load(Path.of(args[2]));
                out.println("labVersionId=" + lab.id());
                out.println("baseSha256=" + lab.baseSha256());
                out.println("configurationSha256=" + lab.configurationSha256());
                out.println("assessment=" + lab.assessment());
                out.println("editableFileCount=" + lab.editablePaths().size());
                out.println("maxFileBytes=" + lab.limits().maxFileBytes());
                out.println("maxSubmissionBytes=" + lab.limits().maxSubmissionBytes());
                return 0;
            }
            WorkerConfig config = WorkerConfig.load(environment, Path.of(System.getProperty("user.home")));
            if (doctor) {
                return doctor(config, out);
            }
            if (project) {
                var report = new ProjectLabRunner(config, environment.getOrDefault("BFL_PROJECT_IMAGE", "bfl-project-sdk:1"))
                        .run(Path.of(args[2]), Path.of(args[4]));
                out.println("Attempt: " + report.attemptId());
                out.println("Lab: " + report.labId());
                out.println("Base SHA-256: " + report.baseSha256());
                out.println("Configuration SHA-256: " + report.configurationSha256());
                out.println("Source SHA-256: " + report.sourceSha256());
                out.println("Changed files: " + report.changedFiles());
                out.println("Outcome: " + report.outcome());
                out.println("Cleanup: " + (report.cleanupSucceeded() ? "SUCCEEDED" : "UNCONFIRMED"));
                for (var test : report.tests()) {
                    out.println((test.passed() ? "PASS " : "FAIL ") + test.name() + ": " + test.message());
                }
                section(out, "Compiler diagnostics", report.compilerOutput());
                section(out, "Application log", report.applicationLog());
                section(out, "Message", report.message());
                return report.outcome().exitCode();
            }
            RunReport report = new JavaLabRunner(config).run(Path.of(args[2]));
            out.println("Attempt: " + report.attemptId());
            out.println("Outcome: " + report.outcome());
            out.println("Source SHA-256: " + report.sourceSha256());
            out.println("Cleanup: " + (report.cleanupSucceeded() ? "SUCCEEDED" : "UNCONFIRMED"));
            section(out, "Compiler diagnostics", report.compilerOutput());
            section(out, "Standard output", report.stdout());
            section(out, "Standard error", report.stderr());
            section(out, "Message", report.message());
            return report.outcome().exitCode();
        } catch (IllegalArgumentException e) {
            err.println("INVALID_INPUT: " + e.getMessage());
            return 2;
        } catch (IOException e) {
            err.println("INFRA_ERROR: " + e.getMessage());
            return 20;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("INTERRUPTED: " + e.getMessage());
            return 130;
        }
    }

    private static int stateCommand(String[] args, Map<String, String> environment, PrintStream out)
            throws IOException, InterruptedException {
        boolean simple = args.length == 1 && (args[0].equals("recover") || args[0].equals("outbox"));
        boolean report = args.length == 2 && args[0].equals("report");
        boolean ack = args.length == 4 && args[0].equals("ack") && args[2].equals("--sha256");
        if (!simple && !report && !ack) throw new IllegalArgumentException("Use recover, outbox, report UUID or ack UUID --sha256 DIGEST");
        var config = WorkerConfig.load(environment, Path.of(System.getProperty("user.home")));
        try (var state = WorkerState.open(config, true)) {
            var store = new AttemptStore(state);
            if (args[0].equals("recover")) {
                int recovered = WorkerRecovery.recover(state, store, new DockerClient(config.dockerExecutable()));
                out.println("Recovery: SUCCEEDED");
                out.println("Recovered attempts: " + recovered);
                out.println("Outbox remains local; no reports uploaded or source rerun.");
            } else if (args[0].equals("outbox")) {
                for (var journal : store.list()) {
                    if (journal.delivery() == AttemptJournal.Delivery.PENDING) {
                        store.verifiedResult(journal.attemptId());
                        out.println(journal.attemptId() + " " + journal.resultSha256() + " " + store.resultPath(journal.attemptId()));
                    }
                }
                out.println("Delivery: LOCAL_ONLY (middleware transport not implemented)");
            } else if (report) {
                section(out, "Durable report", new String(store.verifiedResult(java.util.UUID.fromString(args[1])), java.nio.charset.StandardCharsets.UTF_8));
            } else {
                store.acknowledge(java.util.UUID.fromString(args[1]), args[3]);
                out.println("Local acknowledgement recorded; this command does not prove remote delivery.");
            }
        }
        return 0;
    }

    private static int doctor(WorkerConfig config, PrintStream out) throws IOException, InterruptedException {
        var docker = new DockerClient(config.dockerExecutable());
        var version = docker.command(Duration.ofSeconds(10), "version", "--format", "{{.Server.Version}}");
        if (!version.succeeded()) {
            out.println("Docker: UNAVAILABLE — start Docker Desktop and enable Ubuntu WSL integration");
            return 20;
        }
        out.println("Docker: AVAILABLE (server " + version.stdout().strip() + ")");
        var image = docker.command(Duration.ofSeconds(10), "image", "inspect", config.javaImage());
        out.println("Approved Java image: " + (image.succeeded() ? "AVAILABLE" : "MISSING"));
        out.println("State root: " + config.stateRoot());
        out.println("Scope: local operator only; doctor does not execute code or prove sandbox security");
        return image.succeeded() ? 0 : 20;
    }

    private static void section(PrintStream out, String name, String value) {
        if (!value.isEmpty()) {
            out.println(name + ":");
            // Avoid replaying terminal control sequences emitted by submitted code.
            String readable = value.replaceAll("[\\p{Cc}&&[^\\n\\r\\t]]", "?");
            out.print(readable);
            if (!readable.endsWith("\n")) {
                out.println();
            }
        }
    }

    private static void help(PrintStream out) {
        out.println("""
                Backend Failure Lab — local worker, Java 21
                Commands:
                  java -jar worker/target/bfl-worker.jar doctor
                  java -jar worker/target/bfl-worker.jar run --source PATH/TO/Main.java
                  java -jar worker/target/bfl-worker.jar run-project --lab-root LAB_DIRECTORY --changes REPLACEMENT_DIRECTORY
                  java -jar worker/target/bfl-worker.jar lab-info --lab-root LAB_DIRECTORY
                  java -jar worker/target/bfl-worker.jar recover
                  java -jar worker/target/bfl-worker.jar outbox
                  java -jar worker/target/bfl-worker.jar report ATTEMPT_UUID
                  java -jar worker/target/bfl-worker.jar ack ATTEMPT_UUID --sha256 REPORT_DIGEST

                Configuration: BFL_DOCKER_BIN, BFL_JAVA_IMAGE, BFL_PROJECT_IMAGE, BFL_STATE_ROOT.
                run requires non-root Ubuntu/Linux and an approved cached Java image.
                Only operator-controlled local source is supported in this increment.
                run-project assembles a fixed Spring Boot base and approved replacement Java files.
                Runs reconcile unfinished local attempts before creating new resources.
                Reports remain in a durable local outbox; middleware polling/delivery is not implemented.
                """);
    }
}
