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
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The degeneracy check: with uniform quantities, does this model collapse
 * onto the model of the existing non-overlapping line?
 *
 * <h2>Why this replaces the scenario as originally specified</h2>
 *
 * <p>an earlier scenario was written as a semantic-gap measurement against the quantitative
 * line. Reading the source of the two closest works changed what the useful
 * experiment is: both compute
 * {@code AU = (Σ_{x∈P} u(x)) × count(P) / |P|}, with no term depending on
 * position, so every occurrence of a pattern is worth the same and maximising
 * utility is maximising <em>count</em>. The interesting question is therefore
 * not how far apart the two models are in general — that is a modelling
 * difference, and measuring it proves only that the models differ — but whether
 * this model <em>reduces</em> to theirs exactly when quantities are uniform.
 * A conservative extension is a much stronger claim than a large gap.
 *
 * <h2>The claim splits into two parts of different kinds</h2>
 *
 * <ol>
 *   <li><b>Definitional.</b> With every quantity equal, every occurrence of P
 *       carries {@code Σ_{x∈P} u(x)}, so WMNOS is that constant times the
 *       maximum-cardinality non-overlapping set, and AU becomes
 *       {@code Σu × (Σ_i maxcard_i) / m} — exactly their formula with
 *       {@code count} read as the non-overlapping support. This runner checks
 *       the identity numerically rather than trusting the algebra, because an
 *       implementation can fail an identity its definition satisfies.</li>
 *   <li><b>Algorithmic.</b> The identity holds against the <em>defined</em>
 *       support, the maximum. Whether a particular published implementation
 *       attains that maximum is a claim about that implementation, and settling
 *       it needs that implementation. What can be measured here without it is
 *       the size of the opening: how far a greedy support computation falls
 *       below the defined one, on the real data, at scale. That bounds how much
 *       any greedy-based count could differ.</li>
 * </ol>
 *
 * <p>The second part is deliberately reported as a bound on a class of
 * implementations, not as a measurement of anyone's algorithm.
 */
public final class RunDegeneracy {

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
        int k = parsed.getInt("k", 50);

        QDatabase withQuantities = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        // The whole scenario lives in the uniform-quantity regime: that is where
        // the two models are supposed to coincide.
        QDatabase uniform = DatabaseLoader.withQuantitiesForcedToOne(withQuantities);
        PositionDictionary dictionary = PositionDictionary.build(uniform);

        RunMetadata metadata = RunMetadata.create("degeneracy", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("regime", "quantities forced to one: the regime where the two models should coincide");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        MinerConfig exactConfig = new MinerConfig();
        exactConfig.constraints = constraints;
        exactConfig.k = k;
        exactConfig.maxPatternLength = parsed.getInt("max-pattern-length", 4);
        exactConfig.quantitiesForcedToOne = true;

        RankingComparison.Scored exact = RankingComparison.mine(uniform, exactConfig);

        MinerConfig greedyConfig = exactConfig.copy();
        greedyConfig.selector = MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH;
        RankingComparison.Scored greedy = RankingComparison.mine(uniform, greedyConfig);
        RankingComparison.Result comparison = RankingComparison.compare(exact, greedy);

        // Part 1: check the identity AU = Σu × (Σ_i maxcard_i) / m per pattern.
        int identityChecked = 0;
        int identityFailures = 0;
        // Part 2: per (pattern, sequence) cardinality, exact versus greedy.
        long pairs = 0;
        long pairsWhereGreedyIsShort = 0;
        long totalExactCardinality = 0;
        long totalGreedyCardinality = 0;
        int worstShortfall = 0;

        WmnosWindowDP exactSelector = new WmnosWindowDP(constraints);
        GreedyEarliestFinish greedySelector = new GreedyEarliestFinish();
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());

        for (Pattern pattern : exact.ranking()) {
            double patternUtility = 0;
            for (int j = 0; j < pattern.length(); j++) {
                patternUtility += uniform.externalUtility(pattern.itemAt(j));
            }
            long maxCardinalitySum = 0;
            for (QSequence sequence : uniform.sequences()) {
                List<Occurrence> occurrences = enumerator.enumerate(pattern, sequence);
                if (occurrences.isEmpty()) {
                    continue;
                }
                pairs++;
                int exactCardinality = exactSelector.select(occurrences, false).selectedCount();
                int greedyCardinality = greedySelector.select(occurrences, false).selectedCount();
                maxCardinalitySum += exactCardinality;
                totalExactCardinality += exactCardinality;
                totalGreedyCardinality += greedyCardinality;
                if (greedyCardinality < exactCardinality) {
                    pairsWhereGreedyIsShort++;
                    worstShortfall = Math.max(worstShortfall, exactCardinality - greedyCardinality);
                }
            }
            // Their formula, evaluated here: Σu × count / m with count = the
            // defined (maximum) non-overlapping support.
            double theirFormula = patternUtility * maxCardinalitySum / pattern.length();
            identityChecked++;
            if (Math.abs(theirFormula - exact.scoreOf(pattern)) > 1e-6) {
                identityFailures++;
            }
        }

        double greedySupportRatio = totalExactCardinality == 0
                ? 1.0 : (double) totalGreedyCardinality / totalExactCardinality;

        System.out.println("run_id=" + metadata.runId());
        System.out.println();
        System.out.println("PART 1 - degenerate identity (our model == their formula)");
        System.out.printf("  patterns checked    : %d%n", identityChecked);
        System.out.printf("  mismatches          : %d  ->  %s%n", identityFailures,
                identityFailures == 0 ? "IDENTITY HOLDS" : "IDENTITY FAILS");
        System.out.println();
        System.out.println("PART 2 - the gap a greedy count can fall into");
        System.out.printf("  (pattern, sequence) : %d%n", pairs);
        System.out.printf("  greedy undercounts  : %d (%.2f%%)%n", pairsWhereGreedyIsShort,
                pairs == 0 ? 0.0 : 100.0 * pairsWhereGreedyIsShort / pairs);
        System.out.printf("  support: greedy/max : %.6f  (short by %.4f%%)%n",
                greedySupportRatio, 100 * (1 - greedySupportRatio));
        System.out.printf("  worst shortfall     : %d occurrences on one pair%n", worstShortfall);
        System.out.println();
        System.out.println("PART 3 - effect on the ranking if the greedy count is used");
        System.out.printf("  Jaccard top-%d       : %.4f%n", k, comparison.jaccard());
        System.out.printf("  Kendall tau-b       : %.4f%n", comparison.kendallTauB());
        System.out.printf("  median AU error     : %.4f%n", comparison.errorMedian());

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            Map<String, Object> configuration = new LinkedHashMap<>();
            configuration.put("dataset", datasetName);
            configuration.put("k", k);
            configuration.put("gap_min", constraints.gapMin());
            configuration.put("gap_max", constraints.gapMax());
            configuration.put("span_min", constraints.spanMin());
            configuration.put("span_max", constraints.spanMax());
            configuration.put("max_pattern_length", exactConfig.maxPatternLength);
            configuration.put("quantities_forced_to_one", true);

            Map<String, Object> measured = new LinkedHashMap<>(comparison.asRow());
            measured.put("identity_patterns_checked", identityChecked);
            measured.put("identity_failures", identityFailures);
            measured.put("identity_holds", identityFailures == 0);
            measured.put("pattern_sequence_pairs", pairs);
            measured.put("pairs_where_greedy_undercounts", pairsWhereGreedyIsShort);
            measured.put("greedy_undercount_rate", pairs == 0 ? 0.0 : (double) pairsWhereGreedyIsShort / pairs);
            measured.put("total_max_cardinality", totalExactCardinality);
            measured.put("total_greedy_cardinality", totalGreedyCardinality);
            measured.put("greedy_over_max_support_ratio", greedySupportRatio);
            measured.put("worst_shortfall_on_one_pair", worstShortfall);

            out.writeRow(configuration, Map.of(
                            "sequence_count", uniform.size(),
                            "alphabet_size", uniform.characteristics().alphabetSize()),
                    measured, Map.of("machine_invariant", true));
        }
        System.out.println();
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private RunDegeneracy() {
    }
}
