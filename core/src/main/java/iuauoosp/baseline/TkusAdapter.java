// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.QDatabase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adapter for TKUS, top-k high-utility sequential pattern mining.
 *
 * <p>Group 2 of the baseline plan: same quantitative model, different constraint.
 * Two consequences follow, and both make this the easiest of the external
 * comparisons to interpret.
 *
 * <ul>
 *   <li><b>The conversion is lossless.</b> The SPMF quantitative-sequence format
 *       stores a utility per occurrence, so u(x)·q(x,p,i) survives. Unlike the
 *       non-overlapping baselines, TKUS sees the same data this project mines,
 *       not a flattened version of it.</li>
 *   <li><b>No threshold calibration is needed.</b> TKUS takes k directly, so both
 *       sides return the same number of patterns by construction. The bisection
 *       in {@link ExternalProcessRunner#calibrateThreshold} is for the
 *       threshold-based baselines and has nothing to do here.</li>
 * </ul>
 *
 * <p>What differs is the constraint: TKUS has no non-overlapping condition and no
 * gap or span bounds. A pattern set difference against it therefore measures what
 * the constraint does, which is the point; a runtime difference measures two
 * different workloads and is not a speed claim.
 *
 * <h2>Provenance of the implementation, which must be declared</h2>
 * The copy under {@code third_party/tkus} comes from a sibling project of the
 * same research group and is itself adapted from the SPMF USpan codebase. It is
 * therefore neither the TKUS authors' own implementation nor an independent one.
 * The experimental setup section has to say so and say whose code produced the
 * reported numbers; see {@code third_party/tkus/NOTICE.md} for the licence
 * question that also has to be settled before releasing source.
 *
 * <h2>Interface, verified by running it on 2026-08-07</h2>
 * {@code AlgoTKUS.runAlgorithm(input, output, k)} writes patterns as
 * {@code <(14)(3)(2)(57)>:40}, one per line, and prints statistics on standard
 * output including {@code Patterns found}, {@code minUtility}, {@code Total time}
 * and {@code Memory (peak)}, together with candidate and pruning counts. The
 * statistics are wrapped in ANSI colour escapes, which the parser strips.
 */
public final class TkusAdapter implements ExternalBaseline {

    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\[[;\\d]*m");
    private static final Pattern PATTERN_COUNT =
            Pattern.compile("Patterns found\\s*:\\s*(\\d+)");
    private static final Pattern TOTAL_TIME =
            Pattern.compile("Total time\\s*~\\s*([0-9.]+)\\s*ms");
    private static final Pattern PEAK_MEMORY =
            Pattern.compile("Memory \\(peak\\)\\s*~\\s*([0-9.]+)\\s*MB");
    private static final Pattern MIN_UTILITY =
            Pattern.compile("minUtility\\s*:\\s*(\\d+)");
    private static final Pattern CANDIDATES_TOTAL =
            Pattern.compile("Candidates total\\s*:\\s*(\\d+)");
    private static final Pattern PRUNED_TOTAL =
            Pattern.compile("Candidates pruned \\(total\\)\\s*:\\s*(\\d+)");

    private final Path classesDirectory;
    private final String datasetName;

    /**
     * @param classesDirectory directory holding the compiled TKUS classes and
     *                         {@code TkusRunner}
     */
    public TkusAdapter(Path classesDirectory, String datasetName) {
        this.classesDirectory = classesDirectory;
        this.datasetName = datasetName;
    }

    @Override
    public String name() {
        return "TKUS";
    }

    @Override
    public Path prepareInput(QDatabase db, Path workingDirectory) throws IOException {
        return BaselineFormats.writeSpmfQSequence(db, workingDirectory, datasetName);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The search parameter is k, not a utility threshold. It is rounded because
     * the interface carries a double for the threshold-based baselines.
     */
    @Override
    public List<String> command(Path javaExecutable, Path inputFile, double k) {
        Path output = inputFile.getParent().resolve(datasetName + "_tkus_patterns.txt");
        return List.of(javaExecutable.toString(),
                "-cp", classesDirectory.toAbsolutePath().toString(),
                "TkusRunner",
                inputFile.toAbsolutePath().toString(),
                output.toAbsolutePath().toString(),
                Long.toString(Math.round(k)));
    }

    @Override
    public Result parse(ExternalProcessRunner.Completed completed, Path workingDirectory)
            throws IOException {
        completed.requireSuccess();
        String output = ANSI_ESCAPE.matcher(completed.stdout()).replaceAll("");

        Long patternCount = firstLong(PATTERN_COUNT, output);
        Long millis = null;
        Matcher timeMatcher = TOTAL_TIME.matcher(output);
        if (timeMatcher.find()) {
            millis = Math.round(Double.parseDouble(timeMatcher.group(1)));
        }
        Long memoryBytes = null;
        Matcher memoryMatcher = PEAK_MEMORY.matcher(output);
        if (memoryMatcher.find()) {
            memoryBytes = (long) (Double.parseDouble(memoryMatcher.group(1)) * 1024 * 1024);
        }

        Path patternFile = workingDirectory.resolve(datasetName + "_tkus_patterns.txt");
        List<String> patterns = Files.exists(patternFile)
                ? Files.readAllLines(patternFile)
                : List.of();

        return new Result(patternCount, millis, memoryBytes, patterns);
    }

    /**
     * Machine-invariant counters the program reports. These survive the
     * implementation confound that runtime does not, so they are the part of an
     * external comparison a reader can act on.
     */
    public List<String> invariantCounters(ExternalProcessRunner.Completed completed) {
        String output = ANSI_ESCAPE.matcher(completed.stdout()).replaceAll("");
        List<String> counters = new ArrayList<>();
        addIfPresent(counters, "tkus_min_utility", MIN_UTILITY, output);
        addIfPresent(counters, "tkus_candidates_total", CANDIDATES_TOTAL, output);
        addIfPresent(counters, "tkus_pruned_total", PRUNED_TOTAL, output);
        return counters;
    }

    private static void addIfPresent(List<String> sink, String name, Pattern pattern, String text) {
        Long value = firstLong(pattern, text);
        if (value != null) {
            sink.add(name + "=" + value);
        }
    }

    private static Long firstLong(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : null;
    }
}
