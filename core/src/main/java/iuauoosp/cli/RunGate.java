// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The gate on whether internal utility changes the answer.
 *
 * <h2>an earlier scenario was here until 2026-08-11 and is not any more</h2>
 *
 * <p>This runner also served an earlier scenario — same shape of question, varying the
 * <em>selection rule</em> instead of the model — behind a
 * {@code --baseline-selector} flag. an earlier scenario has since been given its own runner
 * ({@link RunNonOverlapBaselines}), which reports both axes in one table and
 * carries a common-pool control block, so keeping the mode here would leave two
 * implementations of one measurement free to drift. The flag is now refused with
 * a pointer rather than removed silently: a retired flag that is merely ignored
 * produces a directory named for the experiment the caller asked for and filled
 * with a different one.
 *
 * <p>The cost of that consolidation is recorded rather than glossed: this runner
 * measures time under {@link TimingProtocol} and the an earlier scenario runner does not. That
 * is acceptable only because every timing number produced in a session is a
 * feasibility probe anyway and has to be re-measured on an independent
 * machine before it can be claimed.
 *
 * <h2>What the gate asks</h2>
 *
 * <p>The same database is mined twice: once as it is, and once with every
 * quantity forced to one, which is the external-only model the non-overlapping
 * line uses. If the two top-k sets barely differ then position-dependent
 * quantity adds nothing to the ranking, and the paper's emphasis has to move to
 * the complexity and bound results. The rule is written down before the run so
 * the outcome cannot be reinterpreted after seeing it.
 *
 * <h2>How the two rankings are compared</h2>
 * Jaccard is computed on the top-k sets. Rank correlation cannot be, because a
 * pattern in one top-k need not appear in the other. The union of the two sets
 * is taken instead and every pattern in it is scored exactly under <em>both</em>
 * configurations, so both rankings cover the same objects. Kendall tau-b is used
 * because equal average utilities do occur and must be treated as ties rather
 * than broken arbitrarily.
 *
 * <h2>What this can and cannot settle</h2>
 * On a database whose quantities were assigned rather than measured, a large
 * difference shows that the model is sensitive to quantity, not that real
 * quantities behave that way. The pre-registered gate is stated over data with
 * real quantities, and a run on assigned quantities informs it without closing
 * it. The row records which kind of data it used so the distinction survives
 * into the tables.
 */
public final class RunGate {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        boolean realQuantities = parsed.flag("real-quantities");
        // RETIRED 2026-08-11. This flag used to switch the runner into an earlier scenario —
        // varying the selection rule instead of the model. an earlier scenario now has its own
        // runner, and two implementations of one measurement drift apart in
        // exactly the way this file's own comparison code warns about, so the
        // flag is refused rather than quietly ignored: silently running an earlier scenario
        // under an an earlier scenario command line would produce a correctly-named directory
        // holding the wrong experiment.
        String baselineSelector = parsed.get("baseline-selector", "");
        if (!baselineSelector.isBlank()) {
            throw new IllegalArgumentException(
                    "--baseline-selector was removed. This runner now varies the MODEL only: "
                            + "quantity-aware against quantities forced to one.\n"
                            + "To vary the SELECTION RULE instead, run:\n"
                            + "  java -cp core/target/classes iuauoosp.cli.RunNonOverlapBaselines\n"
                            + "iuauoosp.cli.RunNonOverlapBaselines covers both axes "
                            + "in one table, with an identity control arm and a shared-pool control block. "
                            + "It does not measure time, which is the one thing this runner did and it "
                            + "does not.");
                            
                            
        }

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));

        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "10,20,50,100").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase withQuantities = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        QDatabase externalOnly = DatabaseLoader.withQuantitiesForcedToOne(withQuantities);

        RunMetadata metadata = RunMetadata.create("internal-utility-gate", parsed.get("label", ""));
        metadata.put("comparison", "model: with quantities versus quantities forced to one");
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("quantities_are_real", realQuantities);
        // Timings are measured under the protocol rather than taken from one
        // cold call. The correctness columns beside them are invariant by
        // construction, and the protocol's determinism check now proves that
        // rather than assuming it: every repetition must reproduce the checksum.
        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);
        metadata.put("warmup_runs", parsed.getInt("warmup", 3));
        metadata.put("repetitions_override", parsed.getInt("repetitions", 0));

        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%5s %10s %12s %10s %12s %12s %16s %16s%n",
                "k", "jaccard", "kendall_tau", "|union|",
                "auErrMedian", "auErrP90", "msExact", "msBase");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int k : ks) {
                MinerConfig config = new MinerConfig();
                config.constraints = constraints;
                config.k = k;
                config.maxPatternLength = parsed.getInt("max-pattern-length", 4);

                QDatabase exactDb = withQuantities;
                TimingProtocol.Measured<RankingComparison.Scored> exactMeasured =
                        protocol.measure(() -> RankingComparison.mine(exactDb, config),
                                RankingComparison.Scored::checksum);
                RankingComparison.Scored withQ = exactMeasured.value();

                MinerConfig baselineConfig = config.copy();
                baselineConfig.quantitiesForcedToOne = true;
                QDatabase measuredBaselineDb = externalOnly;
                TimingProtocol.Measured<RankingComparison.Scored> baseMeasured =
                        protocol.measure(() -> RankingComparison.mine(measuredBaselineDb, baselineConfig),
                                RankingComparison.Scored::checksum);
                RankingComparison.Scored q1 = baseMeasured.value();

                Set<Pattern> a = withQ.patterns();
                Set<Pattern> b = q1.patterns();
                Set<Pattern> union = new LinkedHashSet<>(a);
                union.addAll(b);
                long intersection = a.stream().filter(b::contains).count();
                double jaccard = union.isEmpty() ? 1.0 : (double) intersection / union.size();

                List<Pattern> ordered = new ArrayList<>(union);
                double[] scoresA = new double[ordered.size()];
                double[] scoresB = new double[ordered.size()];
                for (int i = 0; i < ordered.size(); i++) {
                    scoresA[i] = withQ.scoreOf(ordered.get(i));
                    scoresB[i] = q1.scoreOf(ordered.get(i));
                }
                double tau = RankingComparison.kendallTauB(scoresA, scoresB);

                boolean sameTop1 = !withQ.ranking().isEmpty() && !q1.ranking().isEmpty()
                        && withQ.ranking().get(0).equals(q1.ranking().get(0));

                // How wrong the quantity-free model's average utility is on the
                // same pattern: it is the gate's headline, because a method can
                // return the same top-k and still report every value wrong.
                List<Double> relativeErrors = new ArrayList<>();
                for (int i = 0; i < ordered.size(); i++) {
                    if (scoresA[i] > 0) {
                        relativeErrors.add((scoresA[i] - scoresB[i]) / scoresA[i]);
                    }
                }
                double errMedian = RankingComparison.percentile(relativeErrors, 0.50);
                double errP90 = RankingComparison.percentile(relativeErrors, 0.90);

                System.out.printf("%5d %10.4f %12.4f %10d %12.4f %12.4f %16s %16s%n",
                        k, jaccard, tau, union.size(), errMedian, errP90,
                        exactMeasured.cell(), baseMeasured.cell());

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", config.maxPatternLength);
                configuration.put("quantities_are_real", realQuantities);
                configuration.put("baseline_selector", "quantities-forced-to-one");

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("jaccard_topk", jaccard);
                measured.put("kendall_tau_b_over_union", tau);
                measured.put("intersection_size", intersection);
                measured.put("union_size", union.size());
                measured.put("same_top1_pattern", sameTop1);
                measured.put("topk_checksum_exact", withQ.checksum());
                measured.put("topk_checksum_baseline", q1.checksum());
                measured.put("relative_au_error_median", errMedian);
                measured.put("relative_au_error_p90", errP90);
                measured.put("relative_au_error_max",
                        relativeErrors.stream().mapToDouble(Double::doubleValue).max().orElse(0));
                measured.put("patterns_where_baseline_understates",
                        relativeErrors.stream().filter(d -> d > 1e-12).count());

                Map<String, Object> timings = new LinkedHashMap<>();
                timings.putAll(exactMeasured.asRow("exact"));
                timings.putAll(baseMeasured.asRow("baseline"));
                // Whether the two arms may be reported as differing at all. A
                // gap inside the noise is not a result, and the row says so
                // instead of leaving the reader to compare two means by eye.
                timings.put("arms_separation",
                        exactMeasured.separationFrom(baseMeasured).name());
                // The row carries wall clocks from the timing protocol, so it is
                // machine-dependent as a whole and cannot be replicated by
                // re-running elsewhere. The comparison columns beside them
                // (jaccard, tau, the checksums) are invariant, but a row is
                // classified by its weakest column, not its strongest.
                timings.put("machine_invariant", false);

                out.writeRow(configuration, Map.of(
                                "sequence_count", withQuantities.size(),
                                "alphabet_size", withQuantities.characteristics().alphabetSize(),
                                "quantity_cv", withQuantities.characteristics().quantityCv()),
                        measured, timings);
            }
        }
    }

    private RunGate() {
    }
}
