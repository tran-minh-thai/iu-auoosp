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
import iuauoosp.model.QSequence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Four selection rules on the same pool of patterns, at the same thresholds as the
 * threshold-miss scenario, so that the loss attributable to each relaxation of the
 * exact problem can be read off separately.
 *
 * <h2>The rules</h2>
 * <ol>
 *   <li>{@code window-dp}: exact maximum-utility position-disjoint (one-off) selection,
 *       the algorithm of the paper;</li>
 *   <li>{@code interval-exact}: exact maximum-utility set of pairwise interval-disjoint
 *       occurrences (weighted interval scheduling);</li>
 *   <li>{@code interval-greedy}: greedy earliest-finish interval-disjoint selection;</li>
 *   <li>{@code queue-traversal}: the left-to-right queue traversal of HAOP-Miner's support
 *       routine, with gap and span admission added (the adapted configuration).</li>
 * </ol>
 * Every set an interval rule returns is position-disjoint, and the queue traversal
 * returns one-off occurrences, so each value is at most the value of rule 1; and the
 * greedy interval set is one feasible set of rule 2, so rule 3 never exceeds rule 2.
 * Both inequalities are checked on every pooled pattern, and a violation stops the run.
 * The pool argument of the threshold-miss scenario therefore holds for every pair
 * reported here: for a threshold at or above the pool cutoff, the patterns admitted by
 * any of the rules lie inside the pool mined with rule 1.
 *
 * <h2>The pairs</h2>
 * Each output row compares an arm with a reference at one threshold: the patterns the
 * reference admits that the arm does not (missed), their share, how many the arm
 * understates by more than half, and the mean relative AU shortfall over the patterns
 * the reference admits. Pairs: each rule against {@code window-dp}, and
 * {@code interval-greedy} against {@code interval-exact}.
 *
 * <h2>Original and adapted queue traversal</h2>
 * The published routine has no gap and no span constraint. With {@code --unbounded true}
 * the constraints are set so that neither removes an occurrence, which is the setting
 * in which the traversal is the published routine itself; the exact rule is then run
 * under the same unbounded constraints. {@code --max-sequence-length L} keeps only the
 * sequences of at most L items, because the exact rule is exponential in the span.
 * The two settings are separate runs over the same retained sequences.
 */
public final class RunSelectorLadder {

    private static final String[] ARMS = {"queue-traversal", "interval-greedy", "interval-exact"};

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        int pool = parsed.getInt("pool", 500);
        int thresholdCount = parsed.getInt("thresholds", 12);
        int maxLength = parsed.getInt("max-pattern-length", 4);
        int maxSequenceLength = parsed.getInt("max-sequence-length", 0);
        boolean unbounded = Boolean.parseBoolean(parsed.get("unbounded", "false"));

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        int sequencesBefore = db.size();
        if (maxSequenceLength > 0) {
            db = keepShortSequences(db, maxSequenceLength);
        }
        int longest = 0;
        for (QSequence s : db.sequences()) {
            longest = Math.max(longest, s.length());
        }
        Constraints constraints = unbounded
                ? new Constraints(0, Math.max(1, longest), 2, Math.max(2, longest))
                : new Constraints(parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                        parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));

        MinerConfig exactConfig = new MinerConfig();
        exactConfig.constraints = constraints;
        exactConfig.k = pool;
        exactConfig.maxPatternLength = maxLength;
        exactConfig.selector = MinerConfig.SelectorKind.WINDOW_DP;

        RankingComparison.Scored reference = RankingComparison.mine(db, exactConfig);
        List<Pattern> pooled = new ArrayList<>(reference.ranking());
        if (pooled.isEmpty()) {
            throw new IllegalStateException("The exact pool is empty; nothing to threshold.");
        }

        Map<String, RankingComparison.Scored> scored = new LinkedHashMap<>();
        scored.put("queue-traversal", RankingComparison.mine(db, with(exactConfig,
                MinerConfig.SelectorKind.QUEUE_TRAVERSAL)));
        scored.put("interval-greedy", RankingComparison.mine(db, with(exactConfig,
                MinerConfig.SelectorKind.INTERVAL_EARLIEST_FINISH)));
        scored.put("interval-exact", RankingComparison.mine(db, with(exactConfig,
                MinerConfig.SelectorKind.INTERVAL_EXACT_WEIGHTED)));

        int n = pooled.size();
        Map<String, double[]> au = new LinkedHashMap<>();
        double[] exactAu = new double[n];
        for (int i = 0; i < n; i++) {
            exactAu[i] = reference.scoreOf(pooled.get(i));
        }
        au.put("window-dp", exactAu);
        for (String arm : ARMS) {
            double[] values = new double[n];
            for (int i = 0; i < n; i++) {
                values[i] = scored.get(arm).scoreOf(pooled.get(i));
            }
            au.put(arm, values);
        }
        // The orderings the pool argument rests on. A violation means a selector returned
        // an infeasible set or the exact one is not exact, and no row may be reported.
        for (int i = 0; i < n; i++) {
            double top = exactAu[i];
            double intervalExact = au.get("interval-exact")[i];
            require(au.get("queue-traversal")[i] <= top + 1e-9, pooled.get(i), "queue-traversal > window-dp");
            require(intervalExact <= top + 1e-9, pooled.get(i), "interval-exact > window-dp");
            require(au.get("interval-greedy")[i] <= intervalExact + 1e-9, pooled.get(i),
                    "interval-greedy > interval-exact");
        }

        double cutoff = exactAu[0];
        double highest = exactAu[0];
        for (double v : exactAu) {
            cutoff = Math.min(cutoff, v);
            highest = Math.max(highest, v);
        }

        RunMetadata metadata = RunMetadata.create("selector-ladder", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", RunMetadata.portable(sequenceFile));
        metadata.put("constraints", constraints.encode());
        metadata.put("unbounded", unbounded);
        metadata.put("sequences_before_filter", sequencesBefore);
        metadata.put("sequences_used", db.size());
        metadata.put("max_sequence_length_filter", maxSequenceLength);
        metadata.put("pool_size", n);
        metadata.put("pool_cutoff_au", cutoff);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);
        System.out.println("run_id=" + metadata.runId());
        System.out.printf("pool=%d  AU in range [%.4g , %.4g]  sequences=%d%n", n, cutoff, highest, db.size());

        String[][] pairs = {
                {"queue-traversal", "window-dp"},
                {"interval-greedy", "window-dp"},
                {"interval-exact", "window-dp"},
                {"interval-greedy", "interval-exact"}};
        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int step = 0; step < thresholdCount; step++) {
                double fraction = (double) step / Math.max(1, thresholdCount - 1);
                double tau = cutoff * Math.pow(highest / cutoff, fraction);
                for (String[] pair : pairs) {
                    double[] arm = au.get(pair[0]);
                    double[] ref = au.get(pair[1]);
                    int admittedRef = 0;
                    int admittedArm = 0;
                    int missed = 0;
                    int missedOverHalf = 0;
                    double shortfallSum = 0;
                    for (int i = 0; i < n; i++) {
                        boolean inRef = ref[i] >= tau;
                        if (arm[i] >= tau) {
                            admittedArm++;
                        }
                        if (!inRef) {
                            continue;
                        }
                        admittedRef++;
                        if (arm[i] < tau) {
                            missed++;
                            if (arm[i] < 0.5 * ref[i]) {
                                missedOverHalf++;
                            }
                        }
                        shortfallSum += (ref[i] - arm[i]) / ref[i];
                    }
                    double poolSum = 0;
                    double poolMax = 0;
                    int poolLower = 0;
                    int poolCount = 0;
                    for (int i = 0; i < n; i++) {
                        if (ref[i] <= 0) {
                            continue;
                        }
                        double rel = (ref[i] - arm[i]) / ref[i];
                        poolSum += rel;
                        poolMax = Math.max(poolMax, rel);
                        poolCount++;
                        if (arm[i] < ref[i] - 1e-9) {
                            poolLower++;
                        }
                    }
                    Map<String, Object> configuration = new LinkedHashMap<>();
                    configuration.put("dataset", datasetName);
                    configuration.put("pool", pool);
                    configuration.put("constraints", constraints.encode());
                    configuration.put("max_pattern_length", maxLength);
                    configuration.put("arm", pair[0]);
                    configuration.put("reference", pair[1]);
                    Map<String, Object> measured = new LinkedHashMap<>();
                    measured.put("threshold", tau);
                    measured.put("pool_size", n);
                    measured.put("pool_cutoff_au", cutoff);
                    measured.put("admitted_reference", admittedRef);
                    measured.put("admitted_arm", admittedArm);
                    measured.put("missed", missed);
                    measured.put("missed_share", admittedRef == 0 ? 0.0 : (double) missed / admittedRef);
                    measured.put("missed_understated_over_half", missedOverHalf);
                    measured.put("shortfall_mean_over_reference_admitted",
                            admittedRef == 0 ? 0.0 : shortfallSum / admittedRef);
                    measured.put("pool_shortfall_mean", poolCount == 0 ? 0.0 : poolSum / poolCount);
                    measured.put("pool_shortfall_max", poolMax);
                    measured.put("pool_patterns_scored_lower", poolLower);
                    out.writeRow(configuration, Map.of(
                                    "sequence_count", db.size(),
                                    "alphabet_size", db.characteristics().alphabetSize()),
                            measured, Map.of("machine_invariant", true));
                }
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private static MinerConfig with(MinerConfig base, MinerConfig.SelectorKind kind) {
        MinerConfig c = base.copy();
        c.selector = kind;
        return c;
    }

    private static void require(boolean condition, Pattern pattern, String what) {
        if (!condition) {
            throw new IllegalStateException("Selector ordering violated on pattern " + pattern + ": " + what
                    + ". Each rule returns a feasible set, so this cannot happen; no row may be reported.");
        }
    }

    private static QDatabase keepShortSequences(QDatabase db, int maxLength) {
        List<QSequence> kept = new ArrayList<>();
        int sid = 0;
        for (QSequence s : db.sequences()) {
            if (s.length() <= maxLength) {
                double[] q = new double[s.length()];
                for (int p = 0; p < s.length(); p++) {
                    q[p] = s.quantityAt(p);
                }
                kept.add(new QSequence(sid++, s.itemsView(), q));
            }
        }
        Map<Integer, Double> external = new HashMap<>();
        for (QSequence s : kept) {
            for (int p = 0; p < s.length(); p++) {
                external.put(s.itemAt(p), db.externalUtility(s.itemAt(p)));
            }
        }
        return new QDatabase(db.name() + "_short" + maxLength, kept, external);
    }

    private RunSelectorLadder() {
    }
}
