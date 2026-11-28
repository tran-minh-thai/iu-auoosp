// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.measure.AverageUtility;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Comparison of configurations that produce <em>different</em> answers.
 *
 * <h2>The mirror image of an earlier scenario</h2>
 *
 * <p>an earlier scenario asserts that every arm reproduces the reference checksum, and stops the
 * run when one does not. Here the arms are expected to differ, so the same fact
 * is recorded rather than asserted: {@code result_changed} is a column. The two
 * scenarios are separate tables because mixing them was the mistake the design
 * records as a design decision: swapping the exact selector for greedy changes the average
 * utility, the ranking and the top-k set, which makes it a different method and
 * not an ablated one.
 *
 * <p>A row where {@code result_changed} is false is information, not a failure.
 * The endpoint recurrence is exact when {@code gapMax = 0}, so a configuration
 * at that setting <em>should</em> agree with the window dynamic program; the
 * sweep includes one deliberately, because a claim that a heuristic is exact in
 * a stated regime is worth a measured row rather than a footnote.
 *
 * <h2>Three selection rules, not two</h2>
 *
 * <p>The design originally compared the exact rule against greedy. Measuring the
 * endpoint recurrence against an exhaustive oracle showed it is not optimal once
 * {@code gapMax >= 1}, so it is a third rule with its own error profile rather
 * than a synonym for the exact one, and it gets its own arm.
 *
 * <h2>What the normalization arm needs beyond set overlap</h2>
 *
 * <p>Changing the normalization changes what the measure rewards, so reporting
 * only the top-k overlap would hide the shape of the change. Mean pattern length
 * and mean support of the selected patterns are reported for every arm, because
 * a normalization that divides by the occurrence count is expected to shift the
 * ranking toward patterns with fewer, richer occurrences — and that prediction
 * is only checkable with those two columns present.
 */
public final class RunMethodComparison {

    /**
     * @param commensurable whether the arm's average utility is on the same scale
     *        as the reference's. A different selection rule answers the same
     *        question and its values are directly comparable; a different
     *        normalization answers a different question, and the relative-error
     *        columns then measure a change of unit rather than an error. The flag
     *        travels into the raw row so no reader has to know which is which.
     */
    private record Arm(String name, String changes, boolean commensurable,
                       Consumer<MinerConfig> apply) {
    }

    private static final List<Arm> ARMS = List.of(
            new Arm("selector=endpoint-dp", "selection rule", true,
                    c -> c.selector = MinerConfig.SelectorKind.ENDPOINT_DP),
            new Arm("selector=greedy", "selection rule", true,
                    c -> c.selector = MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH),
            new Arm("normalization=by-occurrence-and-length", "measure definition", false,
                    c -> c.normalization = AverageUtility.Normalization.BY_OCCURRENCE_AND_LENGTH));

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));

        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "10,20,50,100").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        PositionDictionary dictionary = PositionDictionary.build(db);

        RunMetadata metadata = RunMetadata.create("method-comparison", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("comparison", "configurations that produce different result sets");
        metadata.put("warmup_runs", parsed.getInt("warmup", 3));
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%5s %-40s %8s %8s %8s %9s %9s %7s %7s%n",
                "k", "arm", "changed", "jaccard", "tau", "errMedian", "errP90", "len", "support");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int k : ks) {
                MinerConfig reference = new MinerConfig();
                reference.constraints = constraints;
                reference.k = k;
                reference.maxPatternLength = parsed.getInt("max-pattern-length", 4);

                TimingProtocol.Measured<RankingComparison.Scored> referenceMeasured =
                        protocol.measure(() -> RankingComparison.mine(db, reference),
                                RankingComparison.Scored::checksum);
                RankingComparison.Scored referenceScored = referenceMeasured.value();
                double referenceLength = meanLength(referenceScored.ranking());
                double referenceSupport = meanSupport(referenceScored.ranking(), db, dictionary, constraints);

                System.out.printf("%5d %-40s %8s %8s %8s %9s %9s %7.2f %7.1f%n",
                        k, "(reference: window-dp, by-length)", "-", "-", "-", "-", "-",
                        referenceLength, referenceSupport);

                for (Arm arm : ARMS) {
                    MinerConfig armConfig = reference.copy();
                    arm.apply().accept(armConfig);

                    TimingProtocol.Measured<RankingComparison.Scored> armMeasured =
                            protocol.measure(() -> RankingComparison.mine(db, armConfig),
                                    RankingComparison.Scored::checksum);
                    RankingComparison.Scored armScored = armMeasured.value();
                    RankingComparison.Result comparison =
                            RankingComparison.compare(referenceScored, armScored);

                    boolean changed = !referenceScored.checksum().equals(armScored.checksum());
                    double armLength = meanLength(armScored.ranking());
                    double armSupport = meanSupport(armScored.ranking(), db, dictionary, constraints);

                    // Printed as n/a rather than as a number when the two arms are
                    // not on one scale: a 0.998 in this column would read as a
                    // catastrophic error when it is the occurrence count showing up
                    // as a unit change.
                    String errMedian = arm.commensurable()
                            ? String.format("%9.4f", comparison.errorMedian()) : "      n/a";
                    String errP90 = arm.commensurable()
                            ? String.format("%9.4f", comparison.errorP90()) : "      n/a";
                    System.out.printf("%5d %-40s %8s %8.4f %8.4f %s %s %7.2f %7.1f%n",
                            k, arm.name(), changed, comparison.jaccard(), comparison.kendallTauB(),
                            errMedian, errP90, armLength, armSupport);

                    Map<String, Object> configuration = new LinkedHashMap<>();
                    configuration.put("dataset", datasetName);
                    configuration.put("arm", arm.name());
                    configuration.put("changes", arm.changes());
                    configuration.put("k", k);
                    configuration.put("gap_min", constraints.gapMin());
                    configuration.put("gap_max", constraints.gapMax());
                    configuration.put("span_min", constraints.spanMin());
                    configuration.put("span_max", constraints.spanMax());
                    configuration.put("max_pattern_length", reference.maxPatternLength);

                    Map<String, Object> measured = new LinkedHashMap<>(comparison.asRow());
                    measured.put("scales_commensurable", arm.commensurable());
                    // For an arm on another scale the informative quantity is the
                    // ratio itself, not an error: it comes out as the occurrence
                    // count, which is what the second normalization divides by.
                    measured.put("median_score_ratio_reference_over_arm",
                            medianRatio(comparison));
                    measured.put("result_changed", changed);
                    measured.put("reference_checksum", referenceScored.checksum());
                    measured.put("arm_checksum", armScored.checksum());
                    measured.put("reference_mean_pattern_length", referenceLength);
                    measured.put("arm_mean_pattern_length", armLength);
                    measured.put("reference_mean_support", referenceSupport);
                    measured.put("arm_mean_support", armSupport);
                    // Three-valued: "below resolution" is not "no difference", and
                    // recording them as one boolean is what let two optimisations be
                    // rejected on unresolvable measurements.
                    measured.put("arms_separation",
                            armMeasured.separationFrom(referenceMeasured).name());

                    Map<String, Object> timings = new LinkedHashMap<>(armMeasured.asRow("arm"));
                    timings.putAll(referenceMeasured.asRow("reference"));
                    // Both arms are timed, so the row is machine-dependent as a
                    // whole. The overlap and checksum columns beside the clocks
                    // are invariant, but a row is classified by its weakest
                    // column: nothing here can be reproduced on another machine
                    // by re-running it.
                    timings.put("machine_invariant", false);

                    out.writeRow(configuration, Map.of(
                                    "sequence_count", db.size(),
                                    "alphabet_size", db.characteristics().alphabetSize(),
                                    "quantity_cv", db.characteristics().quantityCv()),
                            measured, timings);
                }
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /** Median of reference/arm over the union, for arms that are not on one scale. */
    private static double medianRatio(RankingComparison.Result comparison) {
        List<Double> ratios = new ArrayList<>();
        for (int i = 0; i < comparison.referenceScores().length; i++) {
            double arm = comparison.armScores()[i];
            if (arm > 0) {
                ratios.add(comparison.referenceScores()[i] / arm);
            }
        }
        return RankingComparison.percentile(ratios, 0.50);
    }

    private static double meanLength(List<Pattern> patterns) {
        return patterns.isEmpty() ? 0
                : patterns.stream().mapToInt(Pattern::length).average().orElse(0);
    }

    /**
     * Sequences in which the pattern occurs at all, averaged over the top-k.
     *
     * <p>Computed from the enumerator rather than read back off the miner: the
     * question is a property of the database and the pattern, not of whichever
     * selection rule the arm used, and taking it from the arm would make the two
     * columns incomparable in exactly the case they exist to compare.
     */
    private static double meanSupport(List<Pattern> patterns, QDatabase db,
                                      PositionDictionary dictionary, Constraints constraints) {
        if (patterns.isEmpty()) {
            return 0;
        }
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        long total = 0;
        for (Pattern pattern : patterns) {
            for (QSequence sequence : db.sequences()) {
                if (!enumerator.enumerate(pattern, sequence).isEmpty()) {
                    total++;
                }
            }
        }
        return (double) total / patterns.size();
    }

    private RunMethodComparison() {
    }
}
