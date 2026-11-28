// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.QDatabase;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adapter for HUP-Miner, the Python implementation published by its authors at
 * {@code wuc567/Pattern-Mining/HUP-Miner/Algorithms/HUP-Miner.py}.
 *
 * <p>Interface details read from that file on 2026-08-07:
 * <ul>
 *   <li>invoked as {@code python HUP-Miner.py <sequenceFile> <minau> [<minau> ...]},
 *       one run per threshold given;</li>
 *   <li>the utility file path is <em>derived</em> from the sequence file path as
 *       {@code <dir>/utility/<name>_utility.txt}, so the layout written by
 *       {@link BaselineFormats#writeHupMiner} is part of the interface and not a
 *       convention chosen here;</li>
 *   <li>it prints {@code Memory usage: <value>} and
 *       {@code Running time: <n>ms} on standard output.</li>
 * </ul>
 *
 * <p>The program prints its own runtime and memory. Those figures come from a
 * different runtime than the Java measurements and must never be placed in the
 * same column as them; they are kept under their own names so a table cannot mix
 * them by accident.
 *
 * <p>The program does print its pattern count, as {@code Number of AUNP:<n>}.
 * That was established by running it, not by reading the entry point: the count
 * is emitted from inside the mining routine rather than from {@code __main__},
 * so reading only the bottom of the file suggests it is never reported.
 *
 * <h2>Threshold scale</h2>
 * Its threshold is an absolute average utility on its own scale, and the search
 * explodes below the useful range. On an eight-sequence toy database it returned
 * 7 patterns in 1.5 s at 500 and 588 patterns in 7.4 s at 200, but did not finish
 * within 25 s at 50. A run that fails because the threshold is off scale says
 * nothing about the algorithm and must not be reported as if it did; calibrate
 * with {@link ExternalProcessRunner#calibrateThreshold} first.
 */
public final class HupMinerAdapter implements ExternalBaseline {

    private static final Pattern RUNNING_TIME =
            Pattern.compile("Running time:\\s*(\\d+)\\s*ms");
    private static final Pattern MEMORY =
            Pattern.compile("Memory usage:\\s*([0-9.]+)");
    private static final Pattern PATTERN_COUNT =
            Pattern.compile("Number of AUNP:\\s*(\\d+)");

    private final Path scriptPath;
    private final String datasetName;

    public HupMinerAdapter(Path scriptPath, String datasetName) {
        this.scriptPath = scriptPath;
        this.datasetName = datasetName;
    }

    @Override
    public String name() {
        return "HUP-Miner";
    }

    @Override
    public Path prepareInput(QDatabase db, Path workingDirectory) throws IOException {
        return BaselineFormats.writeHupMiner(db, workingDirectory, datasetName);
    }

    @Override
    public List<String> command(Path interpreter, Path inputFile, double threshold) {
        return List.of(interpreter.toString(),
                scriptPath.toAbsolutePath().toString(),
                inputFile.toAbsolutePath().toString(),
                formatThreshold(threshold));
    }

    @Override
    public Result parse(ExternalProcessRunner.Completed completed, Path workingDirectory) {
        completed.requireSuccess();
        String output = completed.stdout();

        Long millis = null;
        Matcher timeMatcher = RUNNING_TIME.matcher(output);
        if (timeMatcher.find()) {
            millis = Long.parseLong(timeMatcher.group(1));
        }

        Long memoryBytes = null;
        Matcher memoryMatcher = MEMORY.matcher(output);
        if (memoryMatcher.find()) {
            // The script reports the difference of a memory-usage sample series;
            // its unit is mebibytes, as produced by memory_usage.
            memoryBytes = (long) (Double.parseDouble(memoryMatcher.group(1)) * 1024 * 1024);
        }

        Long patternCount = null;
        Matcher countMatcher = PATTERN_COUNT.matcher(output);
        if (countMatcher.find()) {
            patternCount = Long.parseLong(countMatcher.group(1));
        }

        return new Result(patternCount, millis, memoryBytes, List.of());
    }

    /**
     * The script passes the threshold through to numeric comparison, and the
     * upstream databases use integral utilities, so an integral threshold is
     * written without a decimal point.
     */
    private static String formatThreshold(double threshold) {
        if (threshold == Math.rint(threshold) && !Double.isInfinite(threshold)) {
            return Long.toString((long) threshold);
        }
        return Double.toString(threshold);
    }
}
