// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.select.NonOverlappingSelector;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What adopting the one-off condition changes in the answer.
 *
 * <p>A companion run has already shown that the one-off and non-overlapping
 * conditions are different relations, and that the second one credits a pattern
 * with more utility than its sequence contains. Both of those are statements
 * about the measure. Neither says whether the difference reaches the result:
 * a ranking method can be built on an unsound measure and still return the same
 * top-k, in which case the argument for one-off is about meaning rather than
 * about output, and the paper has to say so in those words.
 *
 * <p>This runner mines the same database twice, changing one thing — the
 * compatibility relation used by occurrence selection — and compares the two
 * rankings with the shared machinery of {@link RankingComparison}, so Jaccard
 * and Kendall tau-b are defined here exactly as in every other comparison.
 *
 * <h2>Two safeguards, because both failure modes flatter the conclusion</h2>
 *
 * <p><b>Pruning.</b> The upper bounds are proved safe for the one-off condition.
 * Under the non-overlapping relation the quantity they bound is larger, so
 * pruning with them would drop patterns from the arm and make the two rankings
 * differ for a reason that has nothing to do with the condition. The miner
 * refuses that combination outright; this runner sets {@code bound = NONE} on
 * both arms so that the two are also comparable in search effort.
 *
 * <p><b>Exactness.</b> The selector is exact for contiguous occurrences and
 * refuses otherwise, so this comparison runs at {@code gapMax = 0} and says so
 * in its metadata rather than reporting a heuristic as an optimum.
 *
 * <p><b>Correction, 2026-08-15.</b> The restriction above was justified here as
 * "no polynomial algorithm is claimed" for the non-overlapping optimum. That
 * reason was wrong: under a bounded span the sliding-window construction of
 * {@code WmnosWindowDP} carries over, verified against the oracle on 1319
 * instances with 0 mismatches. The restriction to {@code gapMax = 0} is
 * therefore a <em>missing implementation</em>, not a missing algorithm, and it
 * is the thing to remove next — it is what currently keeps the comparison from
 * running in the configuration the paper reports.
 *
 * <p>The identity control is the third safeguard and the one that would catch a
 * wiring mistake: with the pattern length capped at one, no pattern can repeat
 * an item, so Proposition "repeated item is necessary" forces the two arms to
 * agree exactly. A run in which that control does not produce Jaccard 1 and
 * tau 1 has measured its own plumbing rather than the condition.
 */
public final class RunConditionRanking {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        int gapMax = parsed.getInt("gap-max", 0);
        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), gapMax,
                // span-min is 1 here, not the usual 2: with gapMax=0 an occurrence
                // spans exactly the pattern length, so a lower bound of 2 would
                // give the length-1 control no occurrences at all and turn it into
                // a vacuous pass.
                parsed.getInt("span-min", 1), parsed.getInt("span-max", 8));
        if (!NonOverlappingSelector.hasLinearOptimum(constraints)) {
            throw new IllegalArgumentException(
                    "This comparison needs gapMax=0, because NonOverlappingSelector does not "
                            + "yet implement the sliding-window solver that would make a "
                            + "positive gap bound exact. Reporting a heuristic beside an exact "
                            + "one-off value would compare the two conditions with a handicap "
                            + "on one side. The solver is verified in Python and is the next "
                            + "thing to port; this is a missing implementation, not a missing "
                            + "algorithm.");
        }

        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "10,20,50").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        RunMetadata metadata = RunMetadata.create("condition-ranking", parsed.get("label", ""));
        metadata.put("comparison", "occurrence compatibility: one-off versus non-overlapping");
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("gap_max", String.valueOf(gapMax));
        metadata.put("bound", "NONE on both arms; the bounds are safe for one-off only");
        metadata.put("measurement_class", "result property; machine-invariant, no timing");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("dataset=%s  gap=[%d,%d]  span=[%d,%d]  maxPatternLength=%d%n",
                datasetName, constraints.gapMin(), constraints.gapMax(),
                constraints.spanMin(), constraints.spanMax(), maxPatternLength);
        System.out.printf("%5s %6s %10s %12s %9s %14s %14s %12s%n",
                "k", "maxLen", "jaccard", "kendall_tau", "|union|",
                "inflMedian", "inflP90", "repeatFrac");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            // The control comes first so that a broken wiring is visible before
            // any headline number is printed.
            for (int maxLen : new int[]{1, maxPatternLength}) {
                for (int k : ks) {
                    Row row = compare(db, constraints, k, maxLen);
                    System.out.printf("%5d %6d %10.4f %12.4f %9d %14.4f %14.4f %12.4f%s%n",
                            k, maxLen, row.jaccard, row.tau, row.unionSize,
                            row.inflationMedian, row.inflationP90, row.repeatFraction,
                            maxLen == 1 ? "   <- control, must be 1.0000 / 1.0000" : "");

                    Map<String, Object> configuration = new LinkedHashMap<>();
                    configuration.put("dataset", datasetName);
                    configuration.put("k", k);
                    configuration.put("max_pattern_length", maxLen);
                    configuration.put("gap_max", gapMax);
                    configuration.put("is_control", maxLen == 1);
                    Map<String, Object> properties = new LinkedHashMap<>();
                    properties.put("jaccard_topk", row.jaccard);
                    properties.put("kendall_tau_b_over_union", row.tau);
                    properties.put("union_size", row.unionSize);
                    properties.put("inflation_median", row.inflationMedian);
                    properties.put("inflation_p90", row.inflationP90);
                    properties.put("patterns_with_repeated_item_fraction", row.repeatFraction);
                    properties.put("patterns_compared", row.compared);
                    properties.put("same_top1", row.sameTop1);
                    out.writeRow(configuration, properties, Map.of(), Map.of());
                }
            }
        }
        System.out.println("artifact=" + runDir);
    }

    private record Row(double jaccard, double tau, int unionSize, double inflationMedian,
                       double inflationP90, double repeatFraction, int compared,
                       boolean sameTop1) {
    }

    private static Row compare(QDatabase db, Constraints constraints, int k, int maxLen) {
        MinerConfig oneOff = new MinerConfig();
        oneOff.constraints = constraints;
        oneOff.k = k;
        oneOff.maxPatternLength = maxLen;
        // Both arms run unpruned. Leaving the bound on for the one-off arm alone
        // would make the two searches explore different candidate sets, which is
        // a second difference on top of the one under test.
        oneOff.bound = MinerConfig.BoundKind.NONE;

        MinerConfig nonOverlapping = oneOff.copy();
        nonOverlapping.selector = MinerConfig.SelectorKind.NONOVERLAPPING;

        RankingComparison.Scored a = RankingComparison.mine(db, oneOff);
        RankingComparison.Scored b = RankingComparison.mine(db, nonOverlapping);

        Set<Pattern> setA = a.patterns();
        Set<Pattern> setB = b.patterns();
        Set<Pattern> union = new LinkedHashSet<>(setA);
        union.addAll(setB);
        long intersection = setA.stream().filter(setB::contains).count();
        double jaccard = union.isEmpty() ? 1.0 : (double) intersection / union.size();

        List<Pattern> ordered = new ArrayList<>(union);
        double[] scoresA = new double[ordered.size()];
        double[] scoresB = new double[ordered.size()];
        for (int i = 0; i < ordered.size(); i++) {
            scoresA[i] = a.scoreOf(ordered.get(i));
            scoresB[i] = b.scoreOf(ordered.get(i));
        }
        double tau = RankingComparison.kendallTauB(scoresA, scoresB);

        // How much the non-overlapping rule inflates the same pattern's value.
        // Reported beside the set overlap because the two can disagree: the
        // ranking may survive an inflation that is nearly uniform across
        // patterns, and that would itself be the finding.
        List<Double> inflation = new ArrayList<>();
        int withRepeatedItem = 0;
        for (int i = 0; i < ordered.size(); i++) {
            if (scoresA[i] > 0) {
                inflation.add(scoresB[i] / scoresA[i]);
            }
            if (repeatsAnItem(ordered.get(i))) {
                withRepeatedItem++;
            }
        }
        double repeatFraction = ordered.isEmpty() ? 0.0
                : (double) withRepeatedItem / ordered.size();
        boolean sameTop1 = !a.ranking().isEmpty() && !b.ranking().isEmpty()
                && a.ranking().get(0).equals(b.ranking().get(0));

        return new Row(jaccard, tau, union.size(),
                RankingComparison.percentile(inflation, 0.50),
                RankingComparison.percentile(inflation, 0.90),
                repeatFraction, inflation.size(), sameTop1);
    }

    /**
     * Whether the pattern can distinguish the two conditions at all. Reported as
     * a fraction next to every row: a Jaccard of one over patterns that all have
     * pairwise distinct items is forced by the characterisation and says nothing
     * about the conditions.
     */
    private static boolean repeatsAnItem(Pattern p) {
        for (int i = 0; i < p.length(); i++) {
            for (int j = i + 1; j < p.length(); j++) {
                if (p.itemAt(i) == p.itemAt(j)) {
                    return true;
                }
            }
        }
        return false;
    }

    private RunConditionRanking() {
    }
}
