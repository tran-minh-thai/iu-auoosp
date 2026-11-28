// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.baseline.HanpIuGreedy;
import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Baselines that share the non-overlapping conflict relation.
 *
 * <h2>Why this family is measured apart from an earlier scenario and an earlier scenario</h2>
 *
 * <p>an earlier scenario compares against methods that do not impose non-overlap at all and an earlier scenario
 * against methods that rank by support, so neither can attribute a difference to
 * one cause. Every arm here fixes the conflict relation — pairwise
 * position-disjoint occurrences — and varies exactly one other thing. That is
 * what makes the differences attributable.
 *
 * <h2>The gap decomposes along two axes, and the point is to separate them</h2>
 *
 * <p>Against the proposed method two things could each explain a difference, and
 * a single "baseline is worse" row cannot tell them apart:
 *
 * <ol>
 *   <li><b>Internal utility.</b> Arm {@code IUOO-q1} is this method run on the
 *       same database with every quantity flattened to 1. Model, search, bound
 *       and selector are identical, so whatever it loses is attributable to the
 *       quantity dimension alone — the axis the published non-overlapping miners
 *       do not have.</li>
 *   <li><b>The selection rule.</b> Arm {@code HANP+IU-greedy} keeps the
 *       quantities and swaps the exact dynamic program for earliest-finish
 *       greedy, the rule of the counting-based line. It differs from the
 *       proposed method by one enum value.</li>
 * </ol>
 *
 * <p>Reporting them together is what lets the paper say which of the two the
 * contribution rests on, rather than claiming both and having measured neither.
 *
 * <h2>Two blocks, because "what a method returns" and "how it scores" are
 * different questions</h2>
 *
 * <p>Each arm <b>mines independently</b> — that is what a user of that method
 * would actually receive, and it is the row the baseline table needs. But a
 * top-k set difference can also come from search order rather than from scoring,
 * so a second block re-ranks <b>one common candidate pool</b> under each arm's
 * rule. If the two blocks disagree, the difference lives in the search; if they
 * agree, it lives in the objective. Recording only the first would leave that
 * rival explanation unexamined.
 *
 * <p>The common pool is mined at {@code k * pool-factor} and cut to k, never at
 * k itself: two top-k sets cut from one k-sized pool are permutations of one set
 * and Jaccard is then 1.0000 by construction. an earlier scenario shipped that bug once already.
 *
 * <h2>What this runner does not measure</h2>
 *
 * <p>No timing. The published arms of this family (HANP-Miner, HUP-Miner,
 * HAOP-Miner) run as external processes, and a runtime claim against them needs
 * the four timing rules and an independent machine; the numbers here are
 * pattern-set and value counts, which are machine-invariant. Those three arms
 * are declared in {@code scenarios.yaml} and are <b>not</b> run here — the
 * summary line says so explicitly rather than letting a reader infer that six
 * arms were compared when three were.
 */
public final class RunNonOverlapBaselines {

    /** One arm: a name, the database it sees, and the configuration it runs. */
    private record Arm(String name, String isolates, QDatabase db, MinerConfig config) {
    }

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
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);
        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "10,20,50").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        QDatabase flattened = withUnitQuantities(db);

        RunMetadata metadata = RunMetadata.create("non-overlap-baselines", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("arms_run", "IUOO-exact (reference), IUOO-q1, HANP+IU-greedy");
        metadata.put("arms_declared_not_run", "HANP-Miner, HUP-Miner, HAOP-Miner (external processes)");
        metadata.put("measures", "pattern-set and value counts only; no timing, all machine-invariant");
        metadata.put("pool_factor", poolFactor);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.println("reference = IUOO-exact; each arm changes EXACTLY one thing");
        System.out.printf("%6s %-18s %-22s %9s %9s %11s %11s%n",
                "k", "arm", "isolates", "jaccard", "tau", "missed", "median AU error");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata);
             ResultWriter pool = new ResultWriter(runDir.resolve("common_pool.csv"), metadata)) {

            for (int k : ks) {
                MinerConfig base = new MinerConfig();
                base.constraints = constraints;
                base.k = k;
                base.maxPatternLength = maxPatternLength;

                MinerConfig q1 = base.copy();
                MinerConfig greedy = HanpIuGreedy.configFrom(base);

                RankingComparison.Scored reference = RankingComparison.mine(db, base);
                List<Arm> arms = List.of(
                        // Identity control, and it is not decoration. Every other
                        // row reports a difference; without an arm that changes
                        // nothing, a non-zero number could be an artifact of the
                        // comparison plumbing rather than of the arm. This row
                        // must read jaccard 1.0000, 0 missed, 0.0000 error — if it
                        // ever does not, no other row in the file means anything.
                        new Arm("IUOO-exact (control)", "nothing changed", db, base.copy()),
                        new Arm("IUOO-q1", "internal utility", flattened, q1),
                        new Arm("HANP+IU-greedy", "selection rule", db, greedy));

                for (Arm arm : arms) {
                    RankingComparison.Scored scored = RankingComparison.mine(arm.db(), arm.config());
                    RankingComparison.Result result = RankingComparison.compare(reference, scored);

                    // The direction that matters for the paper's claim: how many
                    // of the reference's top-k this arm fails to return. Jaccard
                    // alone is symmetric and hides which side lost what.
                    long missed = reference.ranking().stream()
                            .limit(Math.min(k, reference.ranking().size()))
                            .filter(p -> !scored.patterns().contains(p))
                            .count();
                    long extra = scored.ranking().stream()
                            .limit(Math.min(k, scored.ranking().size()))
                            .filter(p -> !reference.patterns().contains(p))
                            .count();
                    int referenceTop = Math.min(k, reference.ranking().size());

                    System.out.printf("%6d %-18s %-22s %9.4f %9.4f %5d/%-5d %11.4f%n",
                            k, arm.name(), arm.isolates(), result.jaccard(),
                            result.kendallTauB(), missed, referenceTop, result.errorMedian());

                    Map<String, Object> configuration = new LinkedHashMap<>();
                    configuration.put("dataset", datasetName);
                    configuration.put("k", k);
                    configuration.put("arm", arm.name());
                    configuration.put("isolates", arm.isolates());
                    configuration.put("reference", "IUOO-exact");
                    configuration.put("block", "independent-mining");
                    configuration.put("gap_min", constraints.gapMin());
                    configuration.put("gap_max", constraints.gapMax());
                    configuration.put("span_min", constraints.spanMin());
                    configuration.put("span_max", constraints.spanMax());
                    configuration.put("max_pattern_length", maxPatternLength);

                    Map<String, Object> measured = new LinkedHashMap<>(result.asRow());
                    // Denominators travel with the counts. "3 missed" means
                    // nothing without the size of the set it was missed from,
                    // and a zero denominator is an unverified check, not a pass.
                    measured.put("reference_topk_size", referenceTop);
                    measured.put("reference_patterns_missed_by_arm", missed);
                    measured.put("arm_patterns_absent_from_reference", extra);
                    measured.put("reference_checksum", reference.checksum());
                    measured.put("arm_checksum", scored.checksum());

                    out.writeRow(configuration, Map.of(
                                    "sequence_count", db.size(),
                                    "alphabet_size", db.characteristics().alphabetSize(),
                                    "quantity_cv", db.characteristics().quantityCv()),
                            measured, Map.of("machine_invariant", true));
                }

                writeCommonPoolBlock(pool, datasetName, db, flattened, base, poolFactor, k,
                        constraints, maxPatternLength);
            }
        }

        System.out.println();
        System.out.println("No timing here. The three external arms (HANP-Miner, HUP-Miner,");
        System.out.println("HAOP-Miner) run as separate processes and need the timing rules on");
        System.out.println("a dedicated machine; they are NOT run here.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
        System.out.println("common_pool=" + RunMetadata.portable(runDir.resolve("common_pool.csv")));
    }

    /**
     * The control block: one pool of candidates, scored by each arm's rule.
     *
     * <p>A top-k difference in the block above can come from the objective or
     * from the search reaching different candidates. Holding the candidate set
     * fixed removes the second explanation, so the two blocks together say where
     * the difference lives instead of asserting it.
     */
    private static void writeCommonPoolBlock(ResultWriter pool, String datasetName,
                                             QDatabase db, QDatabase flattened,
                                             MinerConfig base, int poolFactor, int k,
                                             Constraints constraints, int maxPatternLength) {
        MinerConfig poolConfig = base.copy();
        poolConfig.k = Math.max(k * poolFactor, k);
        RankingComparison.Scored poolScored = RankingComparison.mine(db, poolConfig);
        List<Pattern> candidates = new ArrayList<>(poolScored.ranking());
        if (candidates.isEmpty()) {
            return;
        }

        MinerConfig q1 = poolConfig.copy();
        MinerConfig greedy = HanpIuGreedy.configFrom(poolConfig);
        RankingComparison.Scored q1Scored = RankingComparison.mine(flattened, q1);
        RankingComparison.Scored greedyScored = RankingComparison.mine(db, greedy);

        record Rule(String name, String isolates, RankingComparison.Scored scored) {
        }
        List<Rule> rules = List.of(
                new Rule("IUOO-q1", "internal utility", q1Scored),
                new Rule("HANP+IU-greedy", "selection rule", greedyScored));

        int top = Math.min(k, candidates.size());
        List<Pattern> referenceTop = candidates.subList(0, top);

        for (Rule rule : rules) {
            double[] referenceScores = new double[candidates.size()];
            double[] armScores = new double[candidates.size()];
            for (int i = 0; i < candidates.size(); i++) {
                referenceScores[i] = poolScored.scoreOf(candidates.get(i));
                armScores[i] = rule.scored().scoreOf(candidates.get(i));
            }
            List<Pattern> armTop = new ArrayList<>(candidates);
            Map<Pattern, Double> byArm = new LinkedHashMap<>();
            for (int i = 0; i < candidates.size(); i++) {
                byArm.put(candidates.get(i), armScores[i]);
            }
            armTop.sort((x, y) -> {
                int c = Double.compare(byArm.get(y), byArm.get(x));
                return c != 0 ? c : x.toString().compareTo(y.toString());
            });
            List<Pattern> armCut = armTop.subList(0, top);
            long intersection = referenceTop.stream().filter(armCut::contains).count();
            long union = 2L * top - intersection;

            Map<String, Object> configuration = new LinkedHashMap<>();
            configuration.put("dataset", datasetName);
            configuration.put("k", k);
            configuration.put("arm", rule.name());
            configuration.put("isolates", rule.isolates());
            configuration.put("reference", "IUOO-exact");
            configuration.put("block", "common-pool-rerank");
            configuration.put("gap_min", constraints.gapMin());
            configuration.put("gap_max", constraints.gapMax());
            configuration.put("span_min", constraints.spanMin());
            configuration.put("span_max", constraints.spanMax());
            configuration.put("max_pattern_length", maxPatternLength);
            configuration.put("pool_factor", poolFactor);

            Map<String, Object> measured = new LinkedHashMap<>();
            measured.put("pool_size", candidates.size());
            measured.put("topk_size", top);
            measured.put("jaccard_topk", union == 0 ? 1.0 : (double) intersection / union);
            measured.put("kendall_tau_b_over_pool",
                    RankingComparison.kendallTauB(referenceScores, armScores));
            measured.put("intersection_size", intersection);
            measured.put("reference_patterns_missed_by_arm", top - intersection);
            measured.put("same_top1_pattern", referenceTop.get(0).equals(armCut.get(0)));

            pool.writeRow(configuration, Map.of("sequence_count", db.size()),
                    measured, Map.of("machine_invariant", true));
        }
    }

    /**
     * The same database with every quantity set to 1.
     *
     * <p>External utility is left untouched: flattening it too would change two
     * things at once and the arm would stop isolating anything. What remains is
     * exactly the published non-overlapping model — utility per item, no
     * quantity — evaluated by this codebase, so the comparison is against the
     * model rather than against someone else's implementation choices.
     */
    private static QDatabase withUnitQuantities(QDatabase db) {
        List<QSequence> flattened = new ArrayList<>(db.size());
        for (QSequence s : db.sequences()) {
            double[] ones = new double[s.length()];
            Arrays.fill(ones, 1.0);
            flattened.add(new QSequence(s.sequenceId(), s.itemsView(), ones));
        }
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (QSequence s : db.sequences()) {
            for (int item : s.itemsView()) {
                external.put(item, db.externalUtility(item));
            }
        }
        return new QDatabase(db.name() + "-q1", flattened, external);
    }

    private RunNonOverlapBaselines() {
    }
}
