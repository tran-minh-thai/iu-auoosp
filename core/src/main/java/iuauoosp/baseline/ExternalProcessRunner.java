// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleFunction;

/**
 * Runs an external baseline and captures everything needed to judge whether the
 * run is usable.
 *
 * <p>A failed or truncated external run is the easiest thing in an experiment to
 * mistake for a property of the problem. This class therefore keeps the exit
 * code, both output streams and the timeout status, and refuses to hand back a
 * result that silently came from a process that did not finish. Reporting a run
 * that died of a wrong parameter as evidence about difficulty turns the
 * experimenter's mistake into a claim.
 */
public final class ExternalProcessRunner {

    /** Everything the process left behind. */
    public record Completed(List<String> command,
                            int exitCode,
                            boolean timedOut,
                            String stdout,
                            String stderr,
                            long wallMillis) {

        public boolean succeeded() {
            return exitCode == 0 && !timedOut;
        }

        /** Throws unless the process finished cleanly, quoting what it printed. */
        public Completed requireSuccess() {
            if (succeeded()) {
                return this;
            }
            throw new IllegalStateException(
                    "External baseline did not complete: command=" + command
                            + " exitCode=" + exitCode + " timedOut=" + timedOut
                            + "\nstdout:\n" + stdout + "\nstderr:\n" + stderr);
        }
    }

    private final Path workingDirectory;
    private final long timeoutSeconds;

    public ExternalProcessRunner(Path workingDirectory, long timeoutSeconds) {
        this.workingDirectory = workingDirectory;
        this.timeoutSeconds = timeoutSeconds;
    }

    public Completed run(List<String> command) throws IOException, InterruptedException {
        Files.createDirectories(workingDirectory);
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workingDirectory.toFile());
        long started = System.nanoTime();
        Process process = builder.start();

        // Both streams are drained on their own threads. A program that fills the
        // pipe buffer while nobody reads it blocks forever, and the run then looks
        // like a timeout caused by the algorithm.
        StringBuilder out = new StringBuilder();
        StringBuilder err = new StringBuilder();
        Thread outReader = drain(process.getInputStream(), out);
        Thread errReader = drain(process.getErrorStream(), err);

        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            process.waitFor();
        }
        outReader.join();
        errReader.join();
        long wallMillis = (System.nanoTime() - started) / 1_000_000;

        return new Completed(List.copyOf(command),
                finished ? process.exitValue() : -1,
                !finished,
                out.toString(),
                err.toString(),
                wallMillis);
    }

    private static Thread drain(java.io.InputStream stream, StringBuilder sink) {
        Thread thread = new Thread(() -> {
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sink.append(line).append('\n');
                }
            } catch (IOException e) {
                sink.append("<stream read failed: ").append(e.getMessage()).append(">\n");
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /**
     * Finds the minimum average-utility threshold at which a baseline returns
     * approximately {@code targetPatternCount} patterns.
     *
     * <p>Comparing at equal numeric thresholds would compare nothing: the
     * baselines measure average utility without internal utility, so their scale
     * differs from the one used here. Equalising the size of the result set puts
     * both methods on the same workload, which is the comparison a reader can
     * interpret.
     *
     * <p>Pattern count falls as the threshold rises, so bisection applies. The
     * search is bounded by an iteration count and reports the bracket it ended
     * with; a calibration that did not converge must be reported as such, not
     * rounded into a number that looks exact.
     *
     * @param countAtThreshold runs the baseline and returns its pattern count
     */
    public static Calibration calibrateThreshold(DoubleFunction<Long> countAtThreshold,
                                                 long targetPatternCount,
                                                 double low,
                                                 double high,
                                                 int maxIterations) {
        double lo = low;
        double hi = high;
        double chosen = high;
        long chosenCount = countAtThreshold.apply(high);
        int iterations = 0;

        while (iterations < maxIterations && hi - lo > 1e-9) {
            iterations++;
            double mid = lo + (hi - lo) / 2;
            long count = countAtThreshold.apply(mid);
            chosen = mid;
            chosenCount = count;
            if (count == targetPatternCount) {
                break;
            }
            if (count > targetPatternCount) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return new Calibration(chosen, chosenCount, targetPatternCount, iterations,
                chosenCount == targetPatternCount);
    }

    /** Outcome of a threshold calibration, including whether it actually converged. */
    public record Calibration(double threshold,
                              long patternCount,
                              long targetPatternCount,
                              int iterations,
                              boolean converged) {
    }
}
