package io.github.muditvijay.bfl.worker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Runs an argument list without a shell; drains both pipes so a child cannot block on a full pipe. */
public final class ProcessRunner {
    private ProcessRunner() { }

    public enum Status { EXITED, TIMED_OUT, OUTPUT_LIMIT_EXCEEDED }

    public record Result(Status status, int exitCode, String stdout, String stderr, long durationMs) {
        public boolean succeeded() {
            return status == Status.EXITED && exitCode == 0;
        }
    }

    public static Result run(List<String> command, Duration timeout, int outputLimit)
            throws IOException, InterruptedException {
        if (command.isEmpty() || timeout.isNegative() || timeout.isZero() || outputLimit < 1) {
            throw new IllegalArgumentException("Command, positive timeout and output limit are required");
        }
        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).start();
        process.getOutputStream().close();
        var budget = new OutputBudget(outputLimit);
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        var readFailure = new AtomicReference<IOException>();
        Thread outReader = drain(process.getInputStream(), stdout, budget, readFailure);
        Thread errReader = drain(process.getErrorStream(), stderr, budget, readFailure);
        Status status = Status.EXITED;

        try {
            while (true) {
                boolean exited = process.waitFor(50, TimeUnit.MILLISECONDS);
                if (budget.exceeded()) {
                    status = Status.OUTPUT_LIMIT_EXCEEDED;
                    break;
                }
                if (exited) {
                    break;
                }
                if (System.nanoTime() - started >= timeout.toNanos()) {
                    status = Status.TIMED_OUT;
                    break;
                }
            }
        } finally {
            // A Docker exec client can stop while its container keeps running.
            // JavaLabRunner must still confirm container removal separately.
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(3, TimeUnit.SECONDS);
            }
            outReader.join(2000);
            errReader.join(2000);
            if (outReader.isAlive() || errReader.isAlive()) {
                process.getInputStream().close();
                process.getErrorStream().close();
                throw new IOException("Process output pipes did not close");
            }
        }

        if (readFailure.get() != null && status == Status.EXITED) {
            throw new IOException("Failed to capture process output", readFailure.get());
        }
        // A fast child may exit before its final output is drained.
        if (budget.exceeded()) {
            status = Status.OUTPUT_LIMIT_EXCEEDED;
        }
        int exitCode = process.isAlive() ? -1 : process.exitValue();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        return new Result(status, exitCode, stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8), elapsed);
    }

    private static Thread drain(InputStream source, ByteArrayOutputStream destination,
                                OutputBudget budget, AtomicReference<IOException> failure) {
        return Thread.ofVirtual().start(() -> {
            try (source) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = source.read(buffer)) != -1) {
                    budget.capture(destination, buffer, read);
                }
            } catch (IOException e) {
                failure.compareAndSet(null, e);
            }
        });
    }

    private static final class OutputBudget {
        private int remaining;
        private boolean exceeded;

        private OutputBudget(int limit) { remaining = limit; }

        synchronized void capture(ByteArrayOutputStream target, byte[] bytes, int length) {
            int accepted = Math.min(remaining, length);
            target.write(bytes, 0, accepted);
            remaining -= accepted;
            if (accepted < length) {
                exceeded = true;
            }
        }

        synchronized boolean exceeded() { return exceeded; }
    }
}
