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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Can the ranking's own margin predict whether internal utility reorders it?
 *
 * <h2>Why this exists</h2>
 * The extended parameter sweep produced a working curve of top-k agreement against
 * {@code cv_between}: at realistic alphabet and realistic item-frequency skew it
 * falls from 1.000 at {@code cv_between = 0} to about 0.16–0.21 at 6, and
 * Yoochoose lands on it to within 0.012. OnlineRetail does not: it is 0.29 more
 * stable than the curve predicts, and that residual survived every quantity-side
 * variable tried — alphabet size, item-frequency skew, sequence geometry — while
 * {@code cv_within} points the wrong way (OnlineRetail varies more within items
 * and is nonetheless more stable).
 *
 * <p>So the predictor is probably not a property of the quantity distribution at
 * all. The natural alternative is a property of the <b>ranking</b>: if the top-k
 * is well separated from what follows it, no perturbation of quantities can
 * reorder it, whatever {@code cv_between} says; if the k-th and (k+1)-th patterns
 * are nearly tied, a small perturbation is enough.
 *
 * <h2>The margin is measured on the cheap arm, and that is the whole point</h2>
 * Every margin here is computed from the <b>baseline</b> ranking — quantities
 * forced to one, the model a counting-based method already has. A criterion
 * computed from the exact arm would be useless: by the time it is available the
 * expensive computation is already done. Measured on the cheap arm it is a
 * <em>decision rule</em>: wide margin, trust the cheap ranking; narrow margin,
 * pay for the exact weighted model. That is the difference between reporting a
 * limitation and shipping a selector.
 *
 * <p>The pool is mined deeper than {@code k} so the patterns just outside the
 * top-k exist to be measured. Mining exactly {@code k} would leave the margin
 * undefined, which is how an early version of the support-ranking scenario came to compute a quantity that
 * was true by construction.
 *
 * <p>Three margin statistics, because they can disagree and it is not yet known
 * which one carries the signal:
 * <ul>
 *   <li>{@code relative_margin_at_k} — the drop from the k-th score to the next,
 *       relative to the k-th. The narrowest reading of "is the boundary tight".</li>
 *   <li>{@code crowding_at_k_1pct} / {@code _5pct} — how many pooled patterns sit
 *       within 1% and 5% of the k-th score. A single close runner-up matters less
 *       than fifty of them.</li>
 *   <li>{@code top_k_spread} — first score over k-th. A top-k spanning an order of
 *       magnitude is held apart by its own structure; a flat one is not.</li>
 * </ul>
 */
public final class RunRankingMargin {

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

        int poolFactor = parsed.getInt("pool-factor", 4);
        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "20,50").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase withQuantities = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        QDatabase externalOnly = DatabaseLoader.withQuantitiesForcedToOne(withQuantities);

        RunMetadata metadata = RunMetadata.create("ranking-margin", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("margin_measured_on", "baseline arm (quantities forced to one), so the "
                + "criterion is available before paying for the exact model");
        metadata.put("pool_factor", poolFactor);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%5s %10s %12s %12s %12s %12s%n",
                "k", "jaccard", "margin@k", "crowd1%", "crowd5%", "spread");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int k : ks) {
                MinerConfig exactConfig = new MinerConfig();
                exactConfig.constraints = constraints;
                exactConfig.k = k;
                exactConfig.maxPatternLength = parsed.getInt("max-pattern-length", 4);
                RankingComparison.Scored exact = RankingComparison.mine(withQuantities, exactConfig);

                // The baseline is mined deep so the patterns just outside its own
                // top-k are available; its top-k is then the first k of that pool.
                MinerConfig poolConfig = exactConfig.copy();
                poolConfig.quantitiesForcedToOne = true;
                poolConfig.k = Math.max(k * poolFactor, k + 1);
                RankingComparison.Scored pool = RankingComparison.mine(externalOnly, poolConfig);

                List<Pattern> poolRanking = pool.ranking();
                if (poolRanking.size() <= k) {
                    throw new IllegalStateException(
                            "The baseline pool for k=" + k + " returned only " + poolRanking.size()
                            + " patterns, so there is nothing beyond the k-th to measure a margin "
                            + "against. Raise --pool-factor or lower k; do not report a margin "
                            + "computed against an empty tail.");
                }

                double[] poolScores = new double[poolRanking.size()];
                for (int i = 0; i < poolRanking.size(); i++) {
                    poolScores[i] = pool.scoreOf(poolRanking.get(i));
                }

                double scoreAtK = poolScores[k - 1];
                double scoreAfterK = poolScores[k];
                double relativeMargin = scoreAtK > 0 ? (scoreAtK - scoreAfterK) / scoreAtK : 0.0;
                long crowding1 = crowding(poolScores, scoreAtK, 0.01);
                long crowding5 = crowding(poolScores, scoreAtK, 0.05);
                double spread = scoreAtK > 0 ? poolScores[0] / scoreAtK : 0.0;

                Set<Pattern> a = exact.patterns();
                Set<Pattern> b = new LinkedHashSet<>(poolRanking.subList(0, k));
                Set<Pattern> union = new LinkedHashSet<>(a);
                union.addAll(b);
                long intersection = a.stream().filter(b::contains).count();
                double jaccard = union.isEmpty() ? 1.0 : (double) intersection / union.size();

                System.out.printf("%5d %10.4f %12.5f %12d %12d %12.3f%n",
                        k, jaccard, relativeMargin, crowding1, crowding5, spread);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("pool_factor", poolFactor);
                configuration.put("pool_size_returned", poolRanking.size());
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", exactConfig.maxPatternLength);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("jaccard_topk", jaccard);
                measured.put("intersection_size", intersection);
                measured.put("baseline_score_at_k", scoreAtK);
                measured.put("baseline_score_after_k", scoreAfterK);
                measured.put("relative_margin_at_k", relativeMargin);
                measured.put("crowding_at_k_1pct", crowding1);
                measured.put("crowding_at_k_5pct", crowding5);
                measured.put("top_k_spread", spread);

                out.writeRow(configuration, Map.of(
                                "sequence_count", withQuantities.size(),
                                "alphabet_size", withQuantities.characteristics().alphabetSize(),
                                "quantity_cv", withQuantities.characteristics().quantityCv()),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /** Pooled patterns whose score lies within {@code tolerance} of the k-th score. */
    private static long crowding(double[] scores, double scoreAtK, double tolerance) {
        double window = Math.abs(scoreAtK) * tolerance;
        long count = 0;
        for (double score : scores) {
            if (Math.abs(score - scoreAtK) <= window) {
                count++;
            }
        }
        return count;
    }

    private RunRankingMargin() {
    }
}
