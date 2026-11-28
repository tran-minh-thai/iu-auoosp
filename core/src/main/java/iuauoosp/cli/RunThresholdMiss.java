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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How many patterns a traversal-defined measure loses at a utility threshold.
 *
 * <h2>Why a threshold and not top-k</h2>
 * The project can already show the reported utility is wrong: median relative error
 * 0.716 on {@code OnlineRetail}, and 58.2% of instances understated in an earlier scenario on
 * MAUE-Miner's own code and quantities. What it could not show is what that costs
 * anyone, because top-k hides the damage — the G2 curve says the ranking often
 * survives, so the same patterns come back in a different order. A **threshold**
 * does not hide it: a pattern whose value is understated by seventy percent simply
 * falls below the line and disappears from the result set. Threshold mining, not
 * top-k, is how this line of work is actually used.
 *
 * <h2>Why the candidate pool is sound</h2>
 * A real threshold miner enumerates every pattern above the threshold; this runner
 * mines a deep top-k pool with the exact selector instead. That is not an
 * approximation for the thresholds reported, because greedy selection can never
 * exceed the optimum — it selects a feasible set, and the optimum is the maximum
 * over feasible sets. Hence {@code AU_greedy(P) <= AU_exact(P)} for every pattern,
 * so for any threshold at or above the pool's cutoff both
 * {@code {P : AU_exact(P) >= tau}} and {@code {P : AU_greedy(P) >= tau}} lie inside
 * the pool. The cutoff travels into every row, and thresholds below it are refused
 * rather than reported with a caveat nobody reads.
 *
 * <h2>What is reported</h2>
 * Per threshold: how many patterns each measure admits, how many the traversal-based
 * measure loses, and — of those lost — how many it understated by more than half.
 * The second figure matters because a pattern missed by a hair is a different
 * complaint from one missed by a factor of two.
 *
 * <h2>Which selector stands for the traversal</h2>
 *
 * <p>{@code --selector queue-traversal} runs the left-to-right queue traversal of
 * HAOP-Miner's support routine, extended with gap and span admission; that is the
 * published rule. {@code --selector greedy-earliest-finish} runs this project's own
 * earliest-finish greedy, which is what this runner used before the flag existed and
 * what it still uses when the flag is absent, so that a command line recorded then
 * still means the same computation. {@code --selector interval-earliest-finish} and
 * {@code --selector interval-leftmost-no-retry} are the two readings of BHAN-Miner's
 * occurrence set: the earliest-finish interval-disjoint set its definition describes,
 * and the leftmost, no-retry procedure it publishes. All four return feasible sets, so
 * the pool argument above holds for each. The choice is written into the metadata and
 * every row, and every row also carries how far below the exact value the baseline
 * scores the pooled patterns.
 */
public final class RunThresholdMiss {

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

        int pool = parsed.getInt("pool", 500);
        int thresholdCount = parsed.getInt("thresholds", 12);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        MinerConfig exactConfig = new MinerConfig();
        exactConfig.constraints = constraints;
        exactConfig.k = pool;
        exactConfig.maxPatternLength = parsed.getInt("max-pattern-length", 4);
        exactConfig.selector = MinerConfig.SelectorKind.WINDOW_DP;

        String selectorName = parsed.get("selector", "greedy-earliest-finish");
        MinerConfig.SelectorKind baselineSelector = switch (selectorName) {
            case "queue-traversal" -> MinerConfig.SelectorKind.QUEUE_TRAVERSAL;
            case "greedy-earliest-finish" -> MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH;
            case "interval-earliest-finish" -> MinerConfig.SelectorKind.INTERVAL_EARLIEST_FINISH;
            case "interval-leftmost-no-retry" -> MinerConfig.SelectorKind.INTERVAL_LEFTMOST_NO_RETRY;
            default -> throw new IllegalArgumentException("--selector must be queue-traversal, "
                    + "greedy-earliest-finish, interval-earliest-finish or interval-leftmost-no-retry, "
                    + "got '" + selectorName + "'");
        };
        MinerConfig traversalConfig = exactConfig.copy();
        traversalConfig.selector = baselineSelector;

        RankingComparison.Scored exact = RankingComparison.mine(db, exactConfig);
        RankingComparison.Scored traversal = RankingComparison.mine(db, traversalConfig);

        List<Pattern> pooled = new ArrayList<>(exact.ranking());
        if (pooled.isEmpty()) {
            throw new IllegalStateException("The exact pool is empty; nothing to threshold.");
        }

        double[] exactAu = new double[pooled.size()];
        double[] traversalAu = new double[pooled.size()];
        for (int i = 0; i < pooled.size(); i++) {
            exactAu[i] = exact.scoreOf(pooled.get(i));
            traversalAu[i] = traversal.scoreOf(pooled.get(i));
            if (traversalAu[i] > exactAu[i] + 1e-9) {
                throw new IllegalStateException(
                        "Pattern " + pooled.get(i) + " scores " + traversalAu[i]
                        + " under " + selectorName + " but only " + exactAu[i] + " under the exact "
                        + "selector. The baseline selects a feasible set and the exact value is the "
                        + "maximum over feasible sets, so this cannot happen; the pool argument of "
                        + "this scenario rests on it. No row from this run may be reported.");
            }
        }

        // How far below the exact value the baseline scores each pooled pattern:
        // the count of patterns scored lower, and the mean and largest relative
        // shortfall over the pool. Patterns with an exact value of zero are left out
        // of the relative figures and counted separately.
        int shortfallPatterns = 0;
        int zeroExact = 0;
        double shortfallSum = 0;
        double shortfallMax = 0;
        int relativeCount = 0;
        for (int i = 0; i < pooled.size(); i++) {
            if (traversalAu[i] < exactAu[i] - 1e-9) {
                shortfallPatterns++;
            }
            if (exactAu[i] <= 0) {
                zeroExact++;
                continue;
            }
            double relative = (exactAu[i] - traversalAu[i]) / exactAu[i];
            shortfallSum += relative;
            shortfallMax = Math.max(shortfallMax, relative);
            relativeCount++;
        }
        double shortfallMean = relativeCount == 0 ? 0.0 : shortfallSum / relativeCount;
        System.out.printf("AU shortfall over the pool: %d of %d patterns scored lower; relative mean %.4f, "
                + "max %.4f (%d patterns with exact AU 0 left out)%n",
                shortfallPatterns, pooled.size(), shortfallMean, shortfallMax, zeroExact);

        // The pool cutoff: the smallest exact AU the pool contains. Thresholds below
        // it would need patterns the search never reached.
        double cutoff = exactAu[0];
        double highest = exactAu[0];
        for (double value : exactAu) {
            cutoff = Math.min(cutoff, value);
            highest = Math.max(highest, value);
        }

        RunMetadata metadata = RunMetadata.create("threshold-miss", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("comparison", "exact WMNOS versus " + selectorName + ", both scored on "
                + "the exact top-" + pool + " pool");
        metadata.put("baseline_selector", baselineSelector.name());
        metadata.put("pool_size", pooled.size());
        metadata.put("pool_cutoff_au", cutoff);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("pool=%d  AU in range [%.4g , %.4g]%n", pooled.size(), cutoff, highest);
        System.out.printf("%14s %10s %12s %8s %10s %14s%n",
                "threshold", "exact", "traversal", "missed", "missed %", ">50% under");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int step = 0; step < thresholdCount; step++) {
                // Geometric spacing between the cutoff and the top of the pool: the
                // interesting behaviour is near the top, where few patterns qualify.
                double fraction = (double) step / Math.max(1, thresholdCount - 1);
                double tau = cutoff * Math.pow(highest / cutoff, fraction);

                int admittedExact = 0;
                int admittedTraversal = 0;
                int missedBadly = 0;
                for (int i = 0; i < pooled.size(); i++) {
                    boolean inExact = exactAu[i] >= tau;
                    boolean inTraversal = traversalAu[i] >= tau;
                    if (inExact) {
                        admittedExact++;
                    }
                    if (inTraversal) {
                        admittedTraversal++;
                    }
                    if (inExact && !inTraversal && traversalAu[i] < 0.5 * exactAu[i]) {
                        missedBadly++;
                    }
                }
                int missed = admittedExact - admittedTraversal;
                double missedShare = admittedExact == 0 ? 0.0 : (double) missed / admittedExact;

                System.out.printf("%14.6g %10d %12d %8d %9.1f%% %14d%n",
                        tau, admittedExact, admittedTraversal, missed,
                        100 * missedShare, missedBadly);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("pool", pool);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", exactConfig.maxPatternLength);
                configuration.put("baseline_selector", baselineSelector.name());

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("threshold", tau);
                measured.put("pool_size", pooled.size());
                measured.put("pool_cutoff_au", cutoff);
                measured.put("patterns_exact", admittedExact);
                measured.put("patterns_traversal", admittedTraversal);
                measured.put("patterns_missed", missed);
                measured.put("missed_share", missedShare);
                measured.put("missed_understated_over_half", missedBadly);
                measured.put("pool_patterns_scored_lower", shortfallPatterns);
                measured.put("pool_au_shortfall_mean", shortfallMean);
                measured.put("pool_au_shortfall_max", shortfallMax);
                measured.put("pool_exact_au_zero", zeroExact);

                out.writeRow(configuration, Map.of(
                                "sequence_count", db.size(),
                                "alphabet_size", db.characteristics().alphabetSize(),
                                "quantity_cv", db.characteristics().quantityCv()),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private RunThresholdMiss() {
    }
}
