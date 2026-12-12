// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * End-to-end ranking by average utility when the candidate set is chosen without looking at the
 * quantities, with and without the rank-invariance certificate.
 *
 * <p>Candidates are the top {@code --pool-k} patterns of the external-only ranking (quantities
 * forced to one), so the candidate set does not depend on the weighted ranking. The question is
 * which weighted top-{@code --top} the user gets and what it costs to get it:
 *
 * <ul>
 *   <li><b>direct</b>: enumerate the occurrences of every candidate and solve the weighted
 *       selection exactly, then sort.</li>
 *   <li><b>certified-occurrence</b>: enumerate once, solve the maximum-cardinality selection, bracket
 *       the realised mean weight of each candidate by the occurrence extremes and by the a priori
 *       mean-and-deviation bracket, and solve the weighted selection only for candidates that
 *       belong to a pair the bracket cannot order and that can still change the top set or its
 *       order.</li>
 *   <li><b>certified-extrema</b>: enumerate once and bracket by the occurrence extremes alone, with
 *       no selection solved for the bracket.</li>
 *   <li><b>certified-item</b>: the same, but with the item-level bracket that reads each sequence
 *       once and enumerates no occurrence for a candidate whose pairs are all decided.</li>
 *   <li><b>certified-auto</b>: brackets a small fixed probe of candidates, counts how many of the
 *       probe pairs the brackets decide, and runs certified-item when that share reaches
 *       {@link #AUTO_MIN_DECIDED_SHARE}, direct otherwise. Both branches are exact.</li>
 * </ul>
 *
 * <p>A certified arm must return the direct arm's top set and order; the run stops otherwise.
 * Work counters (occurrences enumerated, occurrences passed to the selector, exact weighted
 * solves) are machine-invariant; times are written only into a measurement tree.
 */
public final class RunCertifiedRanking {

    /** Per-candidate quantities every arm needs. */
    private record Candidate(Pattern pattern, double bigU, double flat) {
    }

    /** Work done by one arm, in machine-invariant units. */
    private static final class Work {
        long occurrencesEnumerated;
        long occurrencesSolved;
        long weightedSolves;
        long cardinalitySolves;
        long pairsTotal;
        long pairsUndecided;
        long patternsEvaluated;
        long probePairs;
        long probeDecided;
        long probeBrackets;
        long probeUndecided;
        /** -1 not the auto arm, 0 auto chose direct, 1 auto chose the certificate. */
        int autoChoice = -1;
    }

    /** What an arm returns: the top patterns in order with their exact values. */
    private record Answer(List<Pattern> top, double[] values, Work work, double[] phaseMillis) {
        String checksum() {
            return top.toString();
        }
    }

    /**
     * Share of probe pairs the item brackets must decide for the auto arm to use the certificate.
     * Over the eleven databases of the first measurement the share of decided pairs in the whole
     * cut was 0 on eight, 0.08 on one and 0.89 on one (nothing between), so any value in (0.08,
     * 0.89) separates them; 0.25 is the one chosen before the auto arm was ever run.
     */
    static final double AUTO_MIN_DECIDED_SHARE = 0.25;
    /** Probe: this many top-ranked candidates, and this many others spread over the rest of the pool. */
    static final int AUTO_PROBE_TOP = 5;
    static final int AUTO_PROBE_OTHERS = 5;

    private static final String[] PHASES = {"candidates", "enumerate_and_bracket", "weighted_solve", "sort"};

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results-probe"));
        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));
        int poolK = parsed.getInt("pool-k", 100);
        int top = parsed.getInt("top", 20);
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);
        boolean injectFault = parsed.flag("inject-fault");
        String armOrder = parsed.get("arm-order", "forward");
        boolean sequential = parsed.flag("sequential");
        if (!armOrder.equals("forward") && !armOrder.equals("reverse")) {
            throw new IllegalArgumentException("--arm-order must be forward or reverse, got " + armOrder);
        }
        double budgetMillis = parsed.getInt("cell-budget-minutes", 60) * 60_000.0;
        if (top > poolK) {
            throw new IllegalArgumentException("--top " + top + " exceeds --pool-k " + poolK);
        }

        String role = RunTraversalBaseline.treeRole(outputDir);
        boolean declared = "1".equals(System.getenv("IUOO_DEDICATED_MACHINE"));
        boolean measuring = RunTraversalBaseline.recordsTiming(role, declared);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        PositionDictionary dictionary = PositionDictionary.build(db);
        QDatabase unit = DatabaseLoader.withQuantitiesForcedToOne(db);

        RunMetadata metadata = RunMetadata.create("certified-ranking", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("arms", "direct, certified-occurrence, certified-extrema, certified-item, certified-auto");
        metadata.put("output_tree_role", role);
        metadata.put("timing_recorded", measuring);
        metadata.put("candidate_rule", "top pool-k of the external-only ranking (quantities forced to one)");
        metadata.put("fault_injected", injectFault);
        metadata.put("arm_order", armOrder);
        metadata.put("timing_schedule", sequential ? "sequential" : "interleaved-rotating");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.println(measuring ? "timing recorded (measurement tree)"
                : "counters only; time columns are written only into a measurement tree");

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);
        String[] arms = {"direct", "certified-occurrence", "certified-extrema", "certified-item", "certified-auto"};
        // --arms keeps a subset, in the fixed order. The direct arm must stay: every row is
        // compared with it. A subset is how to test whether the other arms in the process
        // change the compiled code, and so the time, of the arms being compared.
        String armsWanted = parsed.get("arms", "");
        if (!armsWanted.isBlank()) {
            List<String> wanted = List.of(armsWanted.split(","));
            for (String w : wanted) {
                if (!java.util.Arrays.asList(arms).contains(w)) {
                    throw new IllegalArgumentException("unknown arm '" + w + "'; known: " + String.join(", ", arms));
                }
            }
            if (!wanted.contains("direct")) {
                throw new IllegalArgumentException("--arms must include direct, the reference of every row");
            }
            arms = java.util.Arrays.stream(arms).filter(wanted::contains).toArray(String[]::new);
        }
        metadata.put("arms", String.join(",", arms));
        if (armOrder.equals("reverse")) {
            java.util.Collections.reverse(java.util.Arrays.asList(arms));
        }
        // Every arm is measured first and compared afterwards against the direct arm,
        // wherever the direct arm sits in the order: the comparison must not depend on
        // which arm ran first, and no extra untimed call is made to obtain the reference
        // (it would warm the code for whichever arm comes next).
        List<String> doneArms = new ArrayList<>();
        List<Answer> answers = new ArrayList<>();
        List<TimingProtocol.Measured<Answer>> timings0 = new ArrayList<>();
        List<java.util.function.Supplier<Answer>> actions = new ArrayList<>();
        for (String arm : arms) {
            actions.add(() -> run(arm, db, unit, dictionary,
                    constraints, poolK, top, maxPatternLength, injectFault));
        }
        // Interleaved by default: the arms are compared with one another, and measured one
        // after another the arm measured first came out up to 7.7% slower than the same code
        // measured last. --sequential restores the earlier protocol, to reproduce old runs.
        List<TimingProtocol.Measured<Answer>> interleaved = null;
        List<List<Integer>> positions = new ArrayList<>();
        if (measuring && !sequential) {
            interleaved = protocol.measureInterleaved(actions, Answer::checksum, budgetMillis, positions);
        }
        for (int a = 0; a < arms.length; a++) {
            String arm = arms[a];
            {
                java.util.function.Supplier<Answer> action = actions.get(a);
                Answer answer;
                TimingProtocol.Measured<Answer> timing = null;
                if (interleaved != null) {
                    timing = interleaved.get(a);
                    answer = timing.value();
                } else if (measuring) {
                    timing = protocol.measure(action, Answer::checksum, budgetMillis);
                    answer = timing.value();
                } else {
                    answer = action.get();
                }
                double[] filled = answer.values().clone();
                for (int r = 0; r < filled.length; r++) {
                    if (Double.isNaN(filled[r])) {
                        Pattern pattern = answer.top().get(r);
                        double bigU = 0;
                        for (int j = 0; j < pattern.length(); j++) {
                            bigU += db.externalUtility(pattern.itemAt(j));
                        }
                        filled[r] = weighted(db, dictionary, constraints,
                                new Candidate(pattern, bigU, 0), new Work());
                    }
                }
                answer = new Answer(answer.top(), filled, answer.work(), answer.phaseMillis());
                doneArms.add(arm);
                answers.add(answer);
                timings0.add(timing);
            }
        }
        Answer reference = answers.get(doneArms.indexOf("direct"));
        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int position = 0; position < doneArms.size(); position++) {
                String arm = doneArms.get(position);
                Answer answer = answers.get(position);
                TimingProtocol.Measured<Answer> timing = timings0.get(position);
                boolean sameValues = sameValues(reference.values(), answer.values());
                boolean sameSet = new java.util.HashSet<>(reference.top()).equals(new java.util.HashSet<>(answer.top()));
                boolean sameOrder = reference.top().equals(answer.top());
                Work w = answer.work();
                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("arm", arm);
                configuration.put("arm_position", position + 1);
                configuration.put("pool_k", poolK);
                configuration.put("top", top);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", maxPatternLength);
                Map<String, Object> counters = new LinkedHashMap<>();
                counters.put("occurrences_enumerated", w.occurrencesEnumerated);
                counters.put("occurrences_solved", w.occurrencesSolved);
                counters.put("weighted_solves_patterns", w.weightedSolves);
                counters.put("cardinality_solves_patterns", w.cardinalitySolves);
                counters.put("patterns_evaluated_exactly", w.patternsEvaluated);
                counters.put("pairs_in_cut", w.pairsTotal);
                counters.put("pairs_undecided", w.pairsUndecided);
                counters.put("auto_probe_pairs", w.probePairs);
                counters.put("auto_probe_pairs_decided", w.probeDecided);
                counters.put("auto_probe_pairs_undecided", w.probeUndecided);
                counters.put("auto_probe_brackets", w.probeBrackets);
                counters.put("auto_choice", w.autoChoice < 0 ? "n/a" : (w.autoChoice == 1 ? "certified-item" : "direct"));
                counters.put("same_top_values_as_direct", sameValues);
                counters.put("same_top_set_as_direct", sameSet);
                counters.put("same_top_order_as_direct", sameOrder);
                Map<String, Object> timings = new LinkedHashMap<>();
                if (measuring && timing != null) {
                    timings.putAll(timing.asRow("time"));
                    timings.put("time_interleaved", interleaved != null);
                    if (interleaved != null) {
                        List<Integer> p = positions.get(position);
                        timings.put("time_mean_position",
                                Math.round(p.stream().mapToInt(Integer::intValue).average().orElse(Double.NaN) * 1000.0) / 1000.0);
                        timings.put("time_positions_each",
                                String.join(";", p.stream().map(String::valueOf).toList()));
                    }
                    for (int i = 0; i < PHASES.length; i++) {
                        timings.put("phase_" + PHASES[i] + "_ms_last_run", answer.phaseMillis()[i]);
                    }
                }
                out.writeRow(configuration, Map.of("sequence_count", db.size(),
                        "alphabet_size", db.characteristics().alphabetSize()), counters, timings);
                System.out.printf("%-22s evaluated=%4d  enumerated=%10d  solved=%10d  undecided=%d/%d  top-values %s%s%n",
                        arm, w.patternsEvaluated, w.occurrencesEnumerated, w.occurrencesSolved,
                        w.pairsUndecided, w.pairsTotal, sameValues ? "match" : "DIFFER",
                        sameOrder ? "" : (sameSet ? "  (order differs on ties)" : "  (SET DIFFERS)"));
                if (!sameValues) {
                    throw new IllegalStateException(arm + " returned weighted top values different from "
                            + "the direct arm; the certificate is wrong or the direct arm is.");
                }
            }
        }
    }

    private static boolean sameValues(double[] a, double[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > 1e-9 * Math.max(1, Math.abs(a[i]))) {
                return false;
            }
        }
        return true;
    }

    private static Answer run(String arm, QDatabase db, QDatabase unit, PositionDictionary dictionary,
                              Constraints constraints, int poolK, int top, int maxPatternLength,
                              boolean injectFault) {
        Work work = new Work();
        double[] phase = new double[PHASES.length];
        long t0 = System.nanoTime();

        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = poolK;
        config.maxPatternLength = maxPatternLength;
        config.quantitiesForcedToOne = true;
        RankingComparison.Scored pool = RankingComparison.mine(unit, config);
        List<Candidate> candidates = new ArrayList<>();
        for (Pattern p : pool.ranking()) {
            double bigU = 0;
            for (int j = 0; j < p.length(); j++) {
                bigU += db.externalUtility(p.itemAt(j));
            }
            candidates.add(new Candidate(p, bigU, pool.scoreOf(p)));
        }
        int n = candidates.size();
        int t = Math.min(top, n);
        long t1 = System.nanoTime();
        phase[0] = (t1 - t0) / 1e6;

        String effective = arm;
        double[][] probed = new double[n][];
        if (arm.equals("certified-auto")) {
            effective = autoProbe(db, constraints, candidates, t, probed, work);
            work.autoChoice = effective.equals("direct") ? 0 : 1;
            long tp = System.nanoTime();
            phase[1] = (tp - t1) / 1e6;
            t1 = tp;
        }

        double[] exact = new double[n];
        boolean[] evaluated = new boolean[n];
        long t2;

        if (effective.equals("direct")) {
            for (int i = 0; i < n; i++) {
                exact[i] = weighted(db, dictionary, constraints, candidates.get(i), work);
                evaluated[i] = true;
            }
            t2 = System.nanoTime();
            phase[2] = (t2 - t1) / 1e6;
            work.patternsEvaluated = n;
        } else {
            double[] lo = new double[n];
            double[] hi = new double[n];
            for (int i = 0; i < n; i++) {
                double[] bracket = effective.equals("certified-item")
                        ? (probed[i] != null ? probed[i] : itemBracket(db, constraints, candidates.get(i)))
                        : occurrenceBracket(db, dictionary, constraints, candidates.get(i), work,
                                !arm.equals("certified-extrema"));
                lo[i] = bracket[0];
                hi[i] = bracket[1];
            }
            long t1b = System.nanoTime();
            phase[1] += (t1b - t1) / 1e6;
            // Pairs with a member of the flat top: undecided pairs force both to be solved exactly.
            boolean[] need = new boolean[n];
            for (int i = 0; i < t; i++) {
                for (int j = i + 1; j < n; j++) {
                    work.pairsTotal++;
                    boolean decided = lo[i] * candidates.get(i).flat() > hi[j] * candidates.get(j).flat();
                    if (injectFault) {
                        decided = decided || lo[i] * candidates.get(i).flat() * 2.0 > hi[j] * candidates.get(j).flat();
                    }
                    if (!decided) {
                        work.pairsUndecided++;
                        need[i] = true;
                        need[j] = true;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                if (need[i]) {
                    exact[i] = weighted(db, dictionary, constraints, candidates.get(i), work);
                    evaluated[i] = true;
                    work.patternsEvaluated++;
                }
            }
            t2 = System.nanoTime();
            phase[2] = (t2 - t1b) / 1e6;
        }

        // Order the flat top plus every exactly solved pattern. Two solved patterns compare by
        // exact value; any other pair was decided, so the flat order is the true order.
        List<Integer> members = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (i < t || evaluated[i]) {
                members.add(i);
            }
        }
        members.sort((a, b) -> {
            if (evaluated[a] && evaluated[b]) {
                int c = Double.compare(exact[b], exact[a]);
                return c != 0 ? c : Integer.compare(a, b);
            }
            return Integer.compare(a, b);
        });
        List<Pattern> topPatterns = new ArrayList<>();
        double[] values = new double[t];
        for (int r = 0; r < t; r++) {
            int i = members.get(r);
            topPatterns.add(candidates.get(i).pattern());
            // A pattern never solved exactly has a decided order and no value. The caller fills the
            // value in after the timed region, so that it neither costs time nor counts as work.
            values[r] = evaluated[i] ? exact[i] : Double.NaN;
        }
        phase[3] = (System.nanoTime() - t2) / 1e6;
        return new Answer(topPatterns, values, work, phase);
    }

    /** Exact weighted average utility of a pattern: enumerate, then the exact selector per sequence. */
    private static double weighted(QDatabase db, PositionDictionary dictionary, Constraints constraints,
                                   Candidate c, Work work) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double total = 0;
        for (QSequence sequence : db.sequences()) {
            List<Occurrence> occ = enumerator.enumerate(c.pattern(), sequence);
            if (occ.isEmpty()) {
                continue;
            }
            work.occurrencesEnumerated += occ.size();
            work.occurrencesSolved += occ.size();
            total += solver.select(occ, false).totalUtility();
        }
        work.weightedSolves++;
        return total / c.pattern().length();
    }

    /**
     * Bracket of the realised mean weight (AU / AU_flat) from enumerated occurrences: the
     * intersection of the occurrence extremes and the a priori mean-and-deviation bracket.
     * Also checks the flat value against its definition U * N / m.
     */
    private static double[] occurrenceBracket(QDatabase db, PositionDictionary dictionary,
                                              Constraints constraints, Candidate c, Work work,
                                              boolean withCardinality) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double omegaMin = Double.POSITIVE_INFINITY;
        double omegaMax = 0;
        long cardinality = 0;
        double muWeighted = 0;
        double deltaWeighted = 0;
        for (QSequence sequence : db.sequences()) {
            List<Occurrence> occ = enumerator.enumerate(c.pattern(), sequence);
            if (occ.isEmpty()) {
                continue;
            }
            work.occurrencesEnumerated += occ.size();
            if (!withCardinality) {
                for (Occurrence o : occ) {
                    double omega = o.utility() / c.bigU();
                    omegaMin = Math.min(omegaMin, omega);
                    omegaMax = Math.max(omegaMax, omega);
                }
                continue;
            }
            List<Occurrence> ones = new ArrayList<>(occ.size());
            double sum = 0;
            for (Occurrence o : occ) {
                ones.add(new Occurrence(o.positions(), 1.0));
                double omega = o.utility() / c.bigU();
                omegaMin = Math.min(omegaMin, omega);
                omegaMax = Math.max(omegaMax, omega);
                sum += omega;
            }
            work.occurrencesSolved += occ.size();
            work.cardinalitySolves++;
            long ni = solver.select(ones, false).selectedCount();
            cardinality += ni;
            if (ni >= 1) {
                double mu = sum / occ.size();
                double var = 0;
                for (Occurrence o : occ) {
                    double d = o.utility() / c.bigU() - mu;
                    var += d * d;
                }
                double sd = Math.sqrt(var / occ.size());
                double r = (double) occ.size() / ni;
                muWeighted += ni * mu;
                deltaWeighted += ni * sd * Math.sqrt(Math.max(0, r - 1));
            }
        }
        if (!withCardinality) {
            return new double[] {omegaMin == Double.POSITIVE_INFINITY ? 0 : omegaMin, omegaMax};
        }
        double fromDefinition = c.bigU() * cardinality / c.pattern().length();
        if (Math.abs(fromDefinition - c.flat()) > 1e-9 * Math.max(1, Math.abs(c.flat()))) {
            throw new IllegalStateException("flat value of " + c.pattern() + " is " + c.flat()
                    + " but U*N/m is " + fromDefinition);
        }
        if (cardinality == 0) {
            return new double[] {0, Double.POSITIVE_INFINITY};
        }
        double mu = muWeighted / cardinality;
        double delta = deltaWeighted / cardinality;
        return new double[] {Math.max(omegaMin, mu - delta), Math.min(omegaMax, mu + delta)};
    }

    /**
     * Cheap probe for the auto arm: bracket a few top-ranked and a few other candidates with the
     * item-level bracket, test every probe pair the way the certificate does, and choose. Brackets
     * computed here are stored in {@code probed} so the certified branch does not recompute them.
     *
     * <p>Early stop. The brackets are computed one at a time, top candidates first in rank order,
     * and the probe stops as soon as the choice can no longer change: when the pairs already
     * decided reach the threshold, or when the pairs already known to be undecided leave too few
     * to reach it. A pair (i, j) is known undecided before both brackets exist when i is bracketed
     * with a zero lower end (nothing is above zero times flat) or j is bracketed with an infinite
     * upper end. The choice is therefore always the one the full probe makes; the early stop only
     * saves brackets. {@code -Diuoo.auto_full_probe=true} computes every bracket, to check that.
     */
    private static String autoProbe(QDatabase db, Constraints constraints, List<Candidate> candidates,
                                    int t, double[][] probed, Work work) {
        int n = candidates.size();
        List<Integer> topIdx = new ArrayList<>();
        for (int i = 0; i < Math.min(AUTO_PROBE_TOP, t); i++) {
            topIdx.add(i);
        }
        List<Integer> otherIdx = new ArrayList<>();
        int rest = n - t;
        for (int m = 0; m < AUTO_PROBE_OTHERS && rest > 0; m++) {
            int j = t + (int) ((m + 0.5) * rest / AUTO_PROBE_OTHERS);
            if (j < n && !otherIdx.contains(j)) {
                otherIdx.add(j);
            }
        }
        // The probe pairs, exactly as before: every top candidate against every other probed
        // candidate, and the top candidates against each other.
        List<int[]> pairs = new ArrayList<>();
        for (int a = 0; a < topIdx.size(); a++) {
            for (int j : otherIdx) {
                pairs.add(new int[] {topIdx.get(a), j});
            }
            for (int b = a + 1; b < topIdx.size(); b++) {
                pairs.add(new int[] {topIdx.get(a), topIdx.get(b)});
            }
        }
        int total = pairs.size();
        work.probePairs = total;
        if (total == 0) {
            return "direct";
        }
        double share = Double.parseDouble(
                System.getProperty("iuoo.auto_min_decided", Double.toString(AUTO_MIN_DECIDED_SHARE)));
        boolean full = Boolean.parseBoolean(System.getProperty("iuoo.auto_full_probe", "false"));
        List<Integer> order = new ArrayList<>(topIdx);
        order.addAll(otherIdx);
        int[] state = new int[total];   // 0 open, 1 decided, 2 undecided
        int decided = 0;
        int undecided = 0;
        for (int i : order) {
            probed[i] = itemBracket(db, constraints, candidates.get(i));
            work.probeBrackets++;
            for (int p = 0; p < total; p++) {
                if (state[p] != 0) {
                    continue;
                }
                int a = pairs.get(p)[0];
                int b = pairs.get(p)[1];
                double[] lo = probed[a];
                double[] hi = probed[b];
                if (lo != null && hi != null) {
                    boolean d = lo[0] * candidates.get(a).flat() > hi[1] * candidates.get(b).flat();
                    state[p] = d ? 1 : 2;
                } else if ((lo != null && !(lo[0] * candidates.get(a).flat() > 0))
                        || (hi != null && Double.isInfinite(hi[1]))) {
                    state[p] = 2;
                }
                if (state[p] == 1) {
                    decided++;
                } else if (state[p] == 2) {
                    undecided++;
                }
            }
            if (!full) {
                if ((double) decided / total >= share
                        || (double) (total - undecided) / total < share) {
                    break;
                }
            }
        }
        work.probeDecided = decided;
        work.probeUndecided = undecided;
        return (double) decided / total >= share ? "certified-item" : "direct";
    }

    /** Item-level bracket: one scan per sequence, no occurrence enumerated. */
    private static double[] itemBracket(QDatabase db, Constraints constraints, Candidate c) {
        double[] b = RunRankingInvariance.itemLevelBound(db, constraints, c.pattern(), c.bigU());
        double lower = b[0] - b[2];
        double upper = b[1] + b[2];
        if (Double.isNaN(lower) || Double.isNaN(upper)) {
            return new double[] {0, Double.POSITIVE_INFINITY};
        }
        return new double[] {Math.max(0, lower), upper};
    }

    private RunCertifiedRanking() {
    }
}
