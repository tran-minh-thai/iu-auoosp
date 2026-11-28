// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Does ranking by average utility differ from ranking by support?
 *
 * <p>Support is the measure the counting-based line optimises. If the two
 * rankings agreed, the utility model would be an expensive way to reproduce a
 * cheap answer, and the paper would have to say so.
 *
 * <h2>Which support definition</h2>
 *
 * <p>"Support" is now two different quantities. The counting line defines
 * non-overlap coordinate-wise, so a position may serve several occurrences; this
 * model defines it position-disjoint. The two differ by 22.8–30.3% on the an earlier scenario
 * population, so a table that says only "support" is ambiguous.
 *
 * <h2>The candidate pool must be larger than k</h2>
 *
 * <p>A first version ranked the utility search's own top-k by support. The two
 * top-k sets were then permutations of one set, so Jaccard came out 1.0000 on
 * every dataset — true by construction and meaningless. The pool is now mined at
 * a much larger k and the two rankings are cut from it, so they can genuinely
 * disagree on membership. The pool is still discovered by an average-utility
 * search, which biases against patterns only support would find; the pool size
 * travels into the row so that bias is visible rather than assumed away.
 *
 * <p>What is ranked here is the <b>position-disjoint</b> support — the maximum
 * number of pairwise position-disjoint occurrences — computed exactly with the
 * window dynamic program under unit weights. That is the support of <em>this</em>
 * model, and it is the honest comparison: it isolates the effect of weighting
 * alone, holding the conflict relation fixed. Ranking against the coordinate-wise
 * support would confound the two axes, and an earlier scenario already measures that axis
 * separately.
 */
public final class RunSupportRanking {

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

        int poolFactor = parsed.getInt("pool-factor", 10);
        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "10,20,50,100").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        PositionDictionary dictionary = PositionDictionary.build(db);

        RunMetadata metadata = RunMetadata.create("support-ranking", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("support_definition", "position-disjoint (this model)");
        metadata.put("pool_factor", poolFactor);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%6s %10s %10s %14s %14s %12s%n",
                "k", "jaccard", "tau", "median AU", "median support", "same top1");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int k : ks) {
                MinerConfig config = new MinerConfig();
                config.constraints = constraints;
                config.k = Math.max(k * poolFactor, k);
                config.maxPatternLength = parsed.getInt("max-pattern-length", 4);

                RankingComparison.Scored byUtility = RankingComparison.mine(db, config);

                // Support of every candidate the utility search reached, scored
                // with the same exact selector under unit weights: the conflict
                // relation is held fixed so only the weighting differs.
                List<Pattern> candidates = new ArrayList<>(byUtility.ranking());
                Map<Pattern, Long> support = new LinkedHashMap<>();
                for (Pattern pattern : candidates) {
                    support.put(pattern, supportOf(pattern, db, dictionary, constraints));
                }
                List<Pattern> bySupport = new ArrayList<>(candidates);
                bySupport.sort(Comparator
                        .comparingLong((Pattern p) -> support.get(p)).reversed()
                        .thenComparing(Pattern::toString));

                int top = Math.min(k, candidates.size());
                List<Pattern> utilityTop = byUtility.ranking().subList(0, top);
                List<Pattern> supportTop = bySupport.subList(0, top);

                long intersection = utilityTop.stream().filter(supportTop::contains).count();
                int unionSize = (int) (2L * top - intersection);
                double jaccard = unionSize == 0 ? 1.0 : (double) intersection / unionSize;

                double[] utilityScores = new double[candidates.size()];
                double[] supportScores = new double[candidates.size()];
                for (int i = 0; i < candidates.size(); i++) {
                    utilityScores[i] = byUtility.scoreOf(candidates.get(i));
                    supportScores[i] = support.get(candidates.get(i));
                }
                double tau = RankingComparison.kendallTauB(utilityScores, supportScores);
                boolean sameTop1 = !utilityTop.isEmpty() && utilityTop.get(0).equals(supportTop.get(0));

                double medianAu = median(utilityScores);
                double medianSupport = median(supportScores);

                System.out.printf("%6d %10.4f %10.4f %14.2f %14.2f %12s%n",
                        k, jaccard, tau, medianAu, medianSupport, sameTop1);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", config.maxPatternLength);
                configuration.put("support_definition", "position_disjoint");
                configuration.put("pool_factor", poolFactor);
                configuration.put("pool_size_requested", config.k);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("candidates_ranked", candidates.size());
                measured.put("jaccard_topk", jaccard);
                measured.put("kendall_tau_b_utility_vs_support", tau);
                measured.put("intersection_size", intersection);
                measured.put("same_top1_pattern", sameTop1);
                measured.put("median_average_utility", medianAu);
                measured.put("median_support", medianSupport);

                out.writeRow(configuration, Map.of(
                                "sequence_count", db.size(),
                                "alphabet_size", db.characteristics().alphabetSize(),
                                "quantity_cv", db.characteristics().quantityCv()),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /** Maximum number of pairwise position-disjoint occurrences, summed over sequences. */
    private static long supportOf(Pattern pattern, QDatabase db,
                                  PositionDictionary dictionary, Constraints constraints) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        long total = 0;
        for (QSequence sequence : db.sequences()) {
            List<Occurrence> occurrences = enumerator.enumerate(pattern, sequence);
            if (occurrences.isEmpty()) {
                continue;
            }
            List<Occurrence> unit = new ArrayList<>(occurrences.size());
            for (Occurrence o : occurrences) {
                unit.add(new Occurrence(o.positions(), 1.0));
            }
            total += solver.select(unit, false).selectedCount();
        }
        return total;
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        java.util.Arrays.sort(copy);
        return copy.length == 0 ? 0 : copy[copy.length / 2];
    }

    private RunSupportRanking() {
    }
}
