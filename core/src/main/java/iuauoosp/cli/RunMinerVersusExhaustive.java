// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The whole ordered top-k output of the miner against exhaustive evaluation.
 *
 * <p>The reference shares no code with the miner: occurrences are enumerated
 * straight from the definition (position tuples, gap, inclusive span), the
 * one-off optimum is found by branching over occurrence subsets, and patterns
 * are ranked by the exact fraction (total utility / pattern length) with ties
 * broken by the smaller item sequence, so a tie is a tie of integers and not of
 * rounded doubles. Data are integer valued for the same reason.
 *
 * <p>For every configuration the compared object is the ORDERED list of
 * (pattern, average utility), its length against min(k, N+), and the miner's
 * heap entries for duplicates. Counters report how many configurations
 * actually exercised each hard case; a zero there means "not tested".
 */
public final class RunMinerVersusExhaustive {

    record Setting(String name, Constraints c, int alphabet, int maxLength, int k, int maxSeqLen) {
    }

    /** Reference result for one database: patterns with a positive value, best first. */
    record Ref(List<Pattern> order, Map<Pattern, long[]> value, int occurrenceCapHits,
               boolean tieAtK, int prefixIneligible, int repeated) {
    }

    static final long TOTAL = 0, LEN = 1;

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path outDir = Path.of(parsed.get("out", "results"));
        int perSetting = parsed.getInt("databases", 150);
        long seed = Long.parseLong(parsed.get("seed", "20261208"));
        String mutation = parsed.get("tie-mutation", "none"); // "reverse-tie": harness self-test

        // --sweep true: the scaling check of item D. Span maximum and pattern length vary on a
        // grid over small databases; the fixed settings and the hand-built cases are not run.
        boolean sweep = Boolean.parseBoolean(parsed.get("sweep", "false"));
        List<Setting> sweepSettings = new ArrayList<>();
        for (int span : new int[] {2, 3, 4, 5, 6, 8, 10}) {
            for (int len = 2; len <= 4; len++) {
                sweepSettings.add(new Setting("sweep_g0-2_s2-" + span + "_L" + len + "_a2_k8",
                        new Constraints(0, 2, 2, span), 2, len, 8, 12));
            }
        }
        List<Setting> settings = sweep ? sweepSettings : List.of(
                new Setting("g0-2_s2-8_L3_a3_k10", new Constraints(0, 2, 2, 8), 3, 3, 10, 12),
                new Setting("g0-1_s2-6_L4_a2_k8", new Constraints(0, 1, 2, 6), 2, 4, 8, 12),
                new Setting("g0-3_s2-10_L3_a2_k5", new Constraints(0, 3, 2, 10), 2, 3, 5, 12),
                // minimum span above what the short prefixes can reach: length-2 prefixes
                // have span at most 3 here, so only longer patterns are eligible.
                new Setting("g0-1_s4-7_L4_a2_k6", new Constraints(0, 1, 4, 7), 2, 4, 6, 12),
                new Setting("g0-2_s5-9_L4_a3_k6", new Constraints(0, 2, 5, 9), 3, 4, 6, 12),
                new Setting("g0-0_s2-6_L4_a2_k4", new Constraints(0, 0, 2, 6), 2, 4, 4, 12),
                // k cut inside a block of equal values is likely with few distinct values.
                new Setting("g0-1_s2-4_L3_a2_k3_ties", new Constraints(0, 1, 2, 4), 2, 3, 3, 8));
        List<String> variants = List.of("default", "threshold-raising", "no-join-no-reach", "all-seeds");

        Random random = new Random(seed);
        Path runDir = outDir.resolve("miner-vs-exhaustive_" + System.currentTimeMillis());
        Files.createDirectories(runDir);
        long configs = 0, mismatches = 0, countChecks = 0, countFailures = 0, dupFailures = 0;
        long tieAtK = 0, prefixIneligible = 0, repeatedPatterns = 0, capHits = 0, fewerThanK = 0;
        long minedPatternsCompared = 0;
        List<String> failures = new ArrayList<>();
        try (PrintWriter log = new PrintWriter(Files.newBufferedWriter(runDir.resolve("configurations.csv")))) {
            log.println("setting,variant,database,k,n_plus,returned,tie_at_k,prefix_ineligible_patterns,repeated_item_patterns,match");
            List<Object[]> work = new ArrayList<>();
            for (Setting s : settings) {
                for (int t = 0; t < perSetting; t++) {
                    work.add(new Object[] {s, randomDatabase(random, s, "r" + t), "r" + t});
                }
            }
            for (Object[] hand : sweep ? List.<Object[]>of() : handCrafted()) {
                work.add(hand);
            }
            for (Object[] w : work) {
                Setting s = (Setting) w[0];
                QDatabase db = (QDatabase) w[1];
                String dbName = (String) w[2];
                Ref ref = reference(db, s, mutation);
                if (ref.occurrenceCapHits() > 0) {
                    // The reference could not evaluate this database exactly, so it is
                    // excluded and counted; comparing against a partial reference would
                    // report the reference's gap as the miner's disagreement.
                    capHits++;
                    continue;
                }
                for (String variant : variants) {
                    MinerConfig config = new MinerConfig();
                    config.constraints = s.c();
                    config.k = s.k();
                    config.maxPatternLength = s.maxLength();
                    switch (variant) {
                        case "threshold-raising" -> config.useThresholdRaising = true;
                        case "no-join-no-reach" -> {
                            config.usePatternJoin = false;
                            config.restrictExtensionsToReachable = false;
                        }
                        case "all-seeds" -> {
                            config.useThresholdRaising = true;
                            config.thresholdRaisingMaxPairs = 1000000;
                        }
                        default -> { }
                    }
                    TopKHeap heap = new IuooMiner(db, config, new Counters(), new PhaseTimer()).mine();
                    List<TopKHeap.Entry> got = heap.sortedDescending();

                    int nPlus = ref.order().size();
                    int expected = Math.min(s.k(), nPlus);
                    countChecks++;
                    boolean ok = got.size() == expected;
                    if (!ok) {
                        countFailures++;
                    }
                    long distinct = got.stream().map(TopKHeap.Entry::pattern).distinct().count();
                    if (distinct != got.size()) {
                        dupFailures++;
                        ok = false;
                    }
                    for (int i = 0; ok && i < expected; i++) {
                        Pattern want = ref.order().get(i);
                        long[] v = ref.value().get(want);
                        double wantAu = (double) v[(int) TOTAL] / v[(int) LEN];
                        if (!got.get(i).pattern().equals(want)
                                || Math.abs(got.get(i).averageUtility() - wantAu) > 1e-9) {
                            ok = false;
                        }
                    }
                    configs++;
                    minedPatternsCompared += expected;
                    if (nPlus < s.k()) {
                        fewerThanK++;
                    }
                    if (variant.equals("default")) {
                        tieAtK += ref.tieAtK() ? 1 : 0;
                        prefixIneligible += ref.prefixIneligible() > 0 ? 1 : 0;
                        repeatedPatterns += ref.repeated() > 0 ? 1 : 0;
                    }
                    if (!ok) {
                        mismatches++;
                        if (failures.size() < 500) {
                            failures.add(s.name() + " " + variant + " " + dbName + " want="
                                    + ref.order().subList(0, expected) + " got="
                                    + got.stream().map(e -> e.pattern() + "@" + e.averageUtility()).toList());
                        }
                    }
                    log.printf("%s,%s,%s,%d,%d,%d,%b,%d,%d,%b%n", s.name(), variant, dbName, s.k(),
                            nPlus, got.size(), ref.tieAtK(), ref.prefixIneligible(), ref.repeated(), ok);
                }
            }
        }
        List<String> summary = new ArrayList<>();
        summary.add("configurations_compared," + configs);
        summary.add("mismatching_configurations," + mismatches);
        summary.add("count_checks_min_k_nplus," + countChecks);
        summary.add("count_failures," + countFailures);
        summary.add("duplicate_pattern_failures," + dupFailures);
        summary.add("ordered_patterns_compared," + minedPatternsCompared);
        summary.add("configs_with_tie_at_rank_k_default_variant," + tieAtK);
        summary.add("configs_with_prefix_below_min_span_and_eligible_descendant," + prefixIneligible);
        summary.add("configs_with_repeated_item_pattern_in_candidates," + repeatedPatterns);
        summary.add("configs_with_fewer_than_k_eligible_patterns," + fewerThanK);
        summary.add("databases_skipped_reference_cap," + capHits);
        summary.add("tie_mutation," + mutation);
        summary.add("seed," + seed);
        summary.add("sweep," + sweep);
        Files.write(runDir.resolve("summary.csv"), summary);
        Files.write(runDir.resolve("failures.txt"), failures);
        summary.forEach(System.out::println);
        failures.forEach(f -> System.out.println("FAIL " + f));
        System.out.println("run_dir=" + runDir);
        System.exit(mismatches == 0 ? 0 : 1);
    }

    /** The hand-built cases the ticket names, each also run through every variant. */
    private static List<Object[]> handCrafted() {
        List<Object[]> out = new ArrayList<>();
        // S = ab, span exactly 2, L = 2, k = 2: exactly one pattern, ab.
        QDatabase ab = new QDatabase("ab", List.of(new QSequence(0, new int[] {1, 2}, new double[] {3, 4})),
                Map.of(1, 2.0, 2, 5.0));
        out.add(new Object[] {new Setting("S=ab_span2_L2_k2", new Constraints(0, 0, 2, 2), 2, 2, 2, 2), ab, "ab"});
        // Repeated characters.
        QDatabase aaaa = new QDatabase("aaaa", List.of(new QSequence(0, new int[] {1, 1, 1, 1, 1, 1},
                new double[] {1, 2, 3, 4, 5, 6})), Map.of(1, 1.0, 2, 1.0));
        out.add(new Object[] {new Setting("repeat-a_L3_k4", new Constraints(0, 2, 2, 6), 2, 3, 4, 6), aaaa, "aaaaaa"});
        // Tie straddling rank k: two symmetric sequences give equal value to a block of patterns.
        QDatabase sym = new QDatabase("sym", List.of(
                new QSequence(0, new int[] {1, 2, 1, 2}, new double[] {2, 2, 2, 2}),
                new QSequence(1, new int[] {2, 1, 2, 1}, new double[] {2, 2, 2, 2})),
                Map.of(1, 3.0, 2, 3.0));
        for (int k = 1; k <= 6; k++) {
            out.add(new Object[] {new Setting("symmetric_tie_k" + k, new Constraints(0, 1, 2, 4), 2, 3, k, 4), sym, "sym"});
        }
        // Prefix below the minimum span with an eligible descendant: span >= 4 needs length 3 here.
        QDatabase pre = new QDatabase("prefix", List.of(new QSequence(0, new int[] {1, 2, 1, 2, 1, 2},
                new double[] {1, 1, 1, 1, 1, 1})), Map.of(1, 1.0, 2, 1.0));
        out.add(new Object[] {new Setting("prefix-below-minspan_L4_k5", new Constraints(0, 1, 4, 6), 2, 4, 5, 6), pre, "prefix"});
        return out;
    }

    static QDatabase randomDatabase(Random random, Setting s, String name) {
        int n = 1 + random.nextInt(3);
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int len = 4 + random.nextInt(s.maxSeqLen() - 3);
            int[] items = new int[len];
            double[] q = new double[len];
            for (int j = 0; j < len; j++) {
                items[j] = 1 + random.nextInt(s.alphabet());
                q[j] = 1 + random.nextInt(3); // few distinct values: ties are frequent
            }
            sequences.add(new QSequence(i, items, q));
        }
        Map<Integer, Double> u = new HashMap<>();
        for (int a = 1; a <= s.alphabet(); a++) {
            u.put(a, (double) (1 + random.nextInt(2)));
        }
        return new QDatabase(name, sequences, u);
    }

    // ---- reference: no code shared with the miner ---------------------------------------------

    static Ref reference(QDatabase db, Setting s, String mutation) {
        Map<Pattern, long[]> value = new HashMap<>();
        Map<Pattern, Boolean> hasOcc = new HashMap<>();
        int capHits = 0;
        List<int[]> all = new ArrayList<>();
        int[] items = new int[s.alphabet()];
        for (int i = 0; i < items.length; i++) {
            items[i] = i + 1;
        }
        for (int len = 1; len <= s.maxLength(); len++) {
            enumerate(items, len, new int[len], 0, all);
        }
        for (int[] p : all) {
            long total = 0;
            boolean any = false;
            for (QSequence seq : db.sequences()) {
                List<long[]> occ = new ArrayList<>(); // {weight, positionMask}
                tuples(db, seq, p, 0, -1, -1, 0, 0L, s.c(), occ);
                if (occ.isEmpty()) {
                    continue;
                }
                any = true;
                if (occ.size() > 40) {
                    capHits++;
                    continue;
                }
                total += best(occ, 0, 0L);
            }
            Pattern pat = new Pattern(p);
            hasOcc.put(pat, any);
            if (any) {
                value.put(pat, new long[] {total, p.length});
            }
        }
        List<Pattern> order = new ArrayList<>(value.keySet());
        Comparator<Pattern> cmp = (x, y) -> {
            long[] a = value.get(x);
            long[] b = value.get(y);
            // a.total / a.len versus b.total / b.len, exactly, larger first.
            int c = Long.compare(b[0] * a[1], a[0] * b[1]);
            if (c != 0) {
                return c;
            }
            return mutation.equals("reverse-tie") ? y.compareTo(x) : x.compareTo(y);
        };
        order.sort(cmp);
        boolean tieAtK = order.size() > s.k() && cmp.compare(order.get(s.k() - 1), order.get(s.k())) != 0
                ? false
                : order.size() > s.k();
        if (order.size() > s.k()) {
            long[] a = value.get(order.get(s.k() - 1));
            long[] b = value.get(order.get(s.k()));
            tieAtK = a[0] * b[1] == b[0] * a[1];
        }
        int prefixIneligible = 0;
        int repeated = 0;
        for (Pattern p : order) {
            if (p.length() > 1) {
                int[] pre = java.util.Arrays.copyOf(p.itemsView(), p.length() - 1);
                // The prefix has no occurrence of its own under the span minimum.
                if (!hasOcc.getOrDefault(new Pattern(pre), false)) {
                    prefixIneligible++;
                }
            }
            int[] it = p.itemsView();
            for (int i = 1; i < it.length; i++) {
                if (it[i] == it[i - 1]) {
                    repeated++;
                    break;
                }
            }
        }
        return new Ref(order, value, capHits, tieAtK, prefixIneligible, repeated);
    }

    private static void enumerate(int[] alphabet, int len, int[] cur, int depth, List<int[]> out) {
        if (depth == len) {
            out.add(cur.clone());
            return;
        }
        for (int a : alphabet) {
            cur[depth] = a;
            enumerate(alphabet, len, cur, depth + 1, out);
        }
    }

    /** All position tuples matching p with the gap and inclusive-span rules, straight from the definition. */
    private static void tuples(QDatabase db, QSequence seq, int[] p, int j, int prev, int first,
                               long weight, long mask, Constraints c, List<long[]> out) {
        if (j == p.length) {
            int span = prev - first + 1;
            if (span >= c.spanMin() && span <= c.spanMax()) {
                out.add(new long[] {weight, mask});
            }
            return;
        }
        for (int t = prev + 1; t < seq.length(); t++) {
            if (seq.itemAt(t) != p[j]) {
                continue;
            }
            if (j > 0) {
                int gap = t - prev - 1;
                if (gap < c.gapMin() || gap > c.gapMax()) {
                    continue;
                }
            }
            long w = (long) (db.externalUtility(p[j]) * seq.quantityAt(t));
            tuples(db, seq, p, j + 1, t, j == 0 ? t : first, weight + w, mask | (1L << t), c, out);
        }
    }

    /** Maximum total weight of pairwise position-disjoint occurrences, by branching. */
    private static long best(List<long[]> occ, int index, long used) {
        if (index == occ.size()) {
            return 0;
        }
        long skip = best(occ, index + 1, used);
        long[] o = occ.get(index);
        if ((o[1] & used) != 0) {
            return skip;
        }
        return Math.max(skip, o[0] + best(occ, index + 1, used | o[1]));
    }

    private RunMinerVersusExhaustive() {
    }
}
