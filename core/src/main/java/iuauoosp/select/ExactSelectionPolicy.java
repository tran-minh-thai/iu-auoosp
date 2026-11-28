// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides, before mining, whether the exact selector is worth paying for.
 *
 * <h2>Why this is not a route inside {@link AdaptiveExactSelector}</h2>
 * That class routes among solvers that are all <b>exact</b>, and its contract is
 * that every route returns the optimum. This decision is different in kind: it
 * gives up the optimum in exchange for the greedy selector's cost, and it does so
 * on an <b>empirical</b> bound rather than a theorem. Mixing the two would let a
 * lossy route hide behind an exactness guarantee, so they stay apart.
 *
 * <h2>The statistic</h2>
 * Local roughness at the pattern-span scale: the mean over sliding windows of
 * width {@code span} of (standard deviation / mean) of the internal utilities in
 * that window. One linear scan of the database, no mining, no occurrence
 * enumeration. The span is the one that matters because two occurrences of a
 * pattern can only compete for positions inside a window that wide — global
 * quantity variation is measurably useless as a predictor (a dataset with global
 * cv 0.534 lost 1.9% of patterns while one with cv 0.515 lost 15.9%).
 *
 * <h2>What the bound rests on, and what it does not</h2>
 * The table is calibrated on <b>59 measured rungs across 7 ladders</b>, spanning
 * two organisms (SARS-CoV-2, <i>Streptococcus pyogenes</i>) and three assay
 * families (nanopore coverage, mRNA-seq, ribosome profiling). "Loss" means what
 * an earlier scenario measures: the share of patterns that a traversal-defined measure drops
 * below a utility threshold that the exact measure admits. It is <b>not</b>
 * relative error in the reported utility, and it is <b>not a theorem</b> — no
 * bound of the form loss &le; f(roughness, span) has been proved. Treat these as
 * calibrated observations that a new dataset may fall outside.
 *
 * <p>Three facts constrain how far this may be pushed, all measured:
 * <ul>
 *   <li><b>A loss below 5% cannot be promised at any roughness.</b> Rungs at
 *       roughness 0.039 and 0.079 lost 5.3% and 7.9%. Smoothing the quantity does
 *       not drive the loss to zero; there is a floor. Hence
 *       {@link #maxRoughnessFor(double)} refuses tolerances under
 *       {@value #ATTAINABLE_FLOOR_PERCENT}%.</li>
 *   <li><b>The bound is one-directional.</b> Below the threshold, greedy was never
 *       observed to lose more than the tolerance. Above it, nothing is predicted —
 *       the loss may be 8% or 24%. This licenses <em>skipping</em> exact selection,
 *       never estimating what exact selection would gain.</li>
 *   <li><b>Roughness alone is not sufficient in general.</b> Occurrence density
 *       matters too: {@code OnlineRetail} has roughness 0.494 — deep in the range
 *       this policy calls unsafe — yet loses only 1.2%, because its effective
 *       alphabet of 3802 means a pattern almost never recurs within one sequence.
 *       The policy errs on the safe side there: it says "run exact" when running
 *       greedy would in fact have been fine, wasting time but not correctness.
 *       {@link Assessment#occurrenceDensity()} is reported so that case is
 *       visible, but it is deliberately <b>not</b> used as a gate. Sweeping the
 *       whole catalogue  found roughness predicting correctly at every
 *       density down to 0.63 — {@code cvq0p52} lost 12.6%, {@code baby} 13.7% —
 *       and over-conservative only at the ~1e-5 of retail, so the uncalibrated
 *       range is 1e-5 to 0.63. The only two datasets below it are both retail,
 *       and two points from one family do not license a lossy gate.</li>
 * </ul>
 */
public final class ExactSelectionPolicy {

    /**
     * Calibrated 2026-08-11 over the 59 rungs. Each entry is the largest observed
     * roughness such that <b>every</b> rung at or below it stayed within the
     * tolerance; the next rung above broke it. The 10% row was 0.214 until a
     * bacterial rung at roughness 0.1868 lost 11.3% and forced it down.
     */
    private static final double[][] TOLERANCE_TO_MAX_ROUGHNESS = {
            {8.0, 0.1497},
            {10.0, 0.1745},
            {12.0, 0.2544},
    };

    /** No tolerance below this was attainable at any measured roughness. */
    public static final double ATTAINABLE_FLOOR_PERCENT = 8.0;

    /**
     * Widest span two occurrences of one pattern can compete over.
     *
     * <p>Two limits bind and the smaller wins: the combinatorial reach of a pattern
     * of {@code maxPatternLength} items separated by at most {@code gapMax} gaps,
     * and the explicit {@code spanMax} constraint. Taking the combinatorial one
     * alone would have measured roughness at span 10 while the calibration was run
     * at span 8 — the same statistic evaluated at a different scale, silently
     * incomparable with the table below.
     */
    public static int spanFor(int maxPatternLength, int gapMax, int spanMax) {
        int reach = maxPatternLength + (maxPatternLength - 1) * gapMax;
        return Math.max(2, Math.min(spanMax, reach));
    }

    /**
     * The largest roughness at which a loss within {@code tolerancePercent} was
     * observed throughout, or empty when that tolerance is below the measured
     * floor. Tolerances between calibrated rows take the next lower row rather
     * than interpolating: interpolation would invent a bound between two
     * measurements that were never separated by one.
     */
    public static java.util.OptionalDouble maxRoughnessFor(double tolerancePercent) {
        if (tolerancePercent < ATTAINABLE_FLOOR_PERCENT) {
            return java.util.OptionalDouble.empty();
        }
        double best = Double.NaN;
        for (double[] row : TOLERANCE_TO_MAX_ROUGHNESS) {
            if (row[0] <= tolerancePercent) {
                best = row[1];
            }
        }
        return Double.isNaN(best) ? java.util.OptionalDouble.empty()
                : java.util.OptionalDouble.of(best);
    }

    /**
     * Mean over sliding windows of width {@code span} of (sd / mean) of the
     * internal utilities. Sequences shorter than the span contribute one window
     * over their whole length rather than being dropped, because dropping them
     * would silently exclude exactly the short sequences that retail databases
     * are made of.
     */
    public static double localRoughness(QDatabase database, int span) {
        if (span < 2) {
            throw new IllegalArgumentException("span must be at least 2, got " + span);
        }
        double sum = 0;
        long windows = 0;
        for (QSequence sequence : database.sequences()) {
            int length = sequence.length();
            if (length < 2) {
                continue;
            }
            int width = Math.min(span, length);
            for (int start = 0; start + width <= length; start++) {
                double mean = 0;
                for (int i = start; i < start + width; i++) {
                    mean += sequence.quantityAt(i);
                }
                mean /= width;
                if (!(mean > 0)) {
                    continue;
                }
                double variance = 0;
                for (int i = start; i < start + width; i++) {
                    double d = sequence.quantityAt(i) - mean;
                    variance += d * d;
                }
                sum += Math.sqrt(variance / width) / mean;
                windows++;
            }
        }
        if (windows == 0) {
            throw new IllegalStateException(
                    "No window carried a positive mean, so roughness is undefined. "
                    + "Reporting a number here would be reporting a measurement that "
                    + "could not be taken.");
        }
        return sum / windows;
    }

    /**
     * Expected occurrences of a length-3 pattern inside one sequence:
     * {@code meanLength / effectiveAlphabet^2}, with the effective alphabet the
     * exponential of the item-distribution entropy rather than the raw count, so
     * that a database with one dominant item is not credited with a large
     * alphabet it never uses.
     */
    public static double occurrenceDensity(QDatabase database) {
        Map<Integer, Long> counts = new HashMap<>();
        long total = 0;
        long lengths = 0;
        int sequences = 0;
        for (QSequence sequence : database.sequences()) {
            if (sequence.length() < 2) {
                continue;
            }
            sequences++;
            lengths += sequence.length();
            for (int p = 0; p < sequence.length(); p++) {
                counts.merge(sequence.itemAt(p), 1L, Long::sum);
                total++;
            }
        }
        if (sequences == 0 || total == 0) {
            return 0;
        }
        double entropy = 0;
        for (long c : counts.values()) {
            double share = (double) c / total;
            entropy -= share * Math.log(share);
        }
        double effectiveAlphabet = Math.exp(entropy);
        return ((double) lengths / sequences) / (effectiveAlphabet * effectiveAlphabet);
    }

    /** What the policy measured and what it concluded, kept together so a run can log both. */
    public record Assessment(double roughness,
                             int span,
                             double occurrenceDensity,
                             double tolerancePercent,
                             boolean exactSelectionRequired,
                             String reason) {
    }

    /**
     * @param tolerancePercent the share of patterns the caller is willing to lose
     *                         at a utility threshold, in percent
     */
    public static Assessment assess(QDatabase database, int maxPatternLength, int gapMax,
                                    int spanMax, double tolerancePercent) {
        int span = spanFor(maxPatternLength, gapMax, spanMax);
        double roughness = localRoughness(database, span);
        double density = occurrenceDensity(database);
        java.util.OptionalDouble bound = maxRoughnessFor(tolerancePercent);
        if (bound.isEmpty()) {
            return new Assessment(roughness, span, density, tolerancePercent, true,
                    String.format("Tolerance %.1f%% is below the measured floor of %.1f%%; "
                            + "no roughness made greedy that close, so exact selection is "
                            + "the only way to meet it.",
                            tolerancePercent, ATTAINABLE_FLOOR_PERCENT));
        }
        double limit = bound.getAsDouble();
        if (roughness <= limit) {
            return new Assessment(roughness, span, density, tolerancePercent, false,
                    String.format("Roughness %.4f at span %d is within the calibrated limit "
                            + "%.4f for %.1f%% loss; greedy suffices.",
                            roughness, span, limit, tolerancePercent));
        }
        return new Assessment(roughness, span, density, tolerancePercent, true,
                String.format("Roughness %.4f at span %d exceeds the calibrated limit %.4f "
                        + "for %.1f%% loss. Above the limit the loss is not predicted — it "
                        + "ranged 8%%–24%% in the calibration — so exact selection is required.",
                        roughness, span, limit, tolerancePercent));
    }


    // ---------------------------------------------------------------------
    // A bound on how often greedy can block more
    // than one optimal occurrence, computable from the sequence and the pattern
    // alone: no mining, no occurrence enumeration.
    //
    // This lives here rather than in the measurement runner so there is ONE
    // implementation. A second copy in a scenario would drift from this one, and
    // the drift would show up as a theorem that "holds" in the runner while the
    // policy decides on something else.
    //
    // WHAT IT DOES NOT YET DO, and the reason is precise: the chain that turns a
    // bound on blocking into a bound on the utility loss is a separate corollary,
    // Λ ≤ |G\X| + (c_max − 1)·|B|, and that |G\X| needs the optimal selection X.
    // So that bound cannot replace the calibrated table above — it bounds the
    // FREQUENCY of blocking, not the loss. Wiring it in as if it decided the
    // greedy-versus-exact question would be exactly the overclaim this file
    // keeps warning about.
    // ---------------------------------------------------------------------

    /** Which of the a priori predicates to apply; separable so each can be measured. */
    public enum Predicates {
        /** A0 ∧ A1 only — the cheap half. */
        A1_ONLY,
        /** A0 ∧ A3 only — measured to be the most selective of the three. */
        A3_ONLY,
        /** A0 ∧ A1 ∧ A2 ∧ A3 — the blocking bound. */
        ALL
    }
    /**
     * Z-hat of the blocking bound: positions passing the a priori predicates. {@code which}
     * selects A1 only (1), A3 only (3), or all three (0) — measured separately
     * because .2 asserted A3 alone is vacuous without measuring it.
     *
     * <p>Uses only the sequence and the pattern: no occurrence enumeration.
     */
    public static int provenBlockingBound(QSequence sequence, Pattern pattern, int spanMax,
                                          int gapMax, Predicates which) {
        int m = pattern.length();
        int step = gapMax + 1;
        int reach = Math.min(spanMax, (m - 1) * step + 1);
        java.util.Map<Integer, Integer> multiplicity = new java.util.HashMap<>();
        for (int j = 0; j < m; j++) {
            multiplicity.merge(pattern.itemAt(j), 1, Integer::sum);
        }
        int length = sequence.length();
        int[][] start = latestStart(sequence, pattern, step);
        int[][] end = earliestEnd(sequence, pattern, step);
        int count = 0;
        for (int t = 0; t < length; t++) {
            // A0 — t must be a position where some occurrence actually ends, since
            // g ↦ end(g) is injective and every g is an occurrence. Without this the
            // count is blind to how sparse the pattern is: it scores positions on the
            // sequence, so it barely moves when patterns are added while |G| grows,
            // and the ratio Ẑ/|G| drifts above 1. latestStart[m-1][t] is the largest
            // possible first position, so it minimises the span — if even that
            // overruns W, nothing ends at t.
            int first = start[m - 1][t];
            if (first == IMPOSSIBLE_START || t - first + 1 > spanMax) {
                continue;
            }
            if ((which == Predicates.A1_ONLY || which == Predicates.ALL) && !a1(sequence, multiplicity, t, step)) {
                continue;
            }
            if (which == Predicates.ALL && !a2(sequence, multiplicity, t, reach, length)) {
                continue;
            }
            if ((which == Predicates.A3_ONLY || which == Predicates.ALL)
                    && !a3(sequence, pattern, t, step, length, start, end, spanMax)) {
                continue;
            }
            count++;
        }
        return count;
    }

    /**
     * canReachStart[j][p]: a valid prefix p_1..p_j can end with p_j at position p.
     * canReachEnd[j][p]:   a valid suffix p_j..p_m can start with p_j at position p.
     *
     * <p>Two O(L·m·G) sweeps. This is what turns A3 from "the items match locally"
     * into "the witness is part of some real occurrence" — without ever listing
     * occurrences, whose number can be far larger than L·m.
     *
     * <p>Still a relaxation: the sweeps do not carry the global span ≤ W budget,
     * so a witness reachable at both ends might only extend to an occurrence that
     * overruns the span. Z-hat therefore remains an upper bound, as the blocking bound needs.
     */
    private static final int IMPOSSIBLE_START = Integer.MIN_VALUE;
    private static final int IMPOSSIBLE_END = Integer.MAX_VALUE;

    /**
     * latestStart[j][p]: over all valid prefixes p_1..p_{j+1} ending with p_{j+1}
     * at position p, the LARGEST first position — the one leaving the most span
     * budget. IMPOSSIBLE_START when no prefix ends there.
     */
    private static int[][] latestStart(QSequence s, Pattern pattern, int step) {
        int m = pattern.length();
        int n = s.length();
        int[][] r = new int[m][n];
        for (int p = 0; p < n; p++) {
            r[0][p] = s.itemAt(p) == pattern.itemAt(0) ? p : IMPOSSIBLE_START;
        }
        for (int j = 1; j < m; j++) {
            for (int p = 0; p < n; p++) {
                r[j][p] = IMPOSSIBLE_START;
                if (s.itemAt(p) != pattern.itemAt(j)) {
                    continue;
                }
                for (int q = Math.max(0, p - step); q < p; q++) {
                    if (r[j - 1][q] != IMPOSSIBLE_START) {
                        r[j][p] = Math.max(r[j][p], r[j - 1][q]);
                    }
                }
            }
        }
        return r;
    }

    /**
     * earliestEnd[j][p]: over all valid suffixes p_{j+1}..p_m starting with
     * p_{j+1} at position p, the SMALLEST last position. Prefix and suffix can be
     * optimised independently: the prefix lies at or before p, the suffix at or
     * after q > p, so they never compete for a position and interact only through
     * the span budget.
     */
    private static int[][] earliestEnd(QSequence s, Pattern pattern, int step) {
        int m = pattern.length();
        int n = s.length();
        int[][] r = new int[m][n];
        for (int p = 0; p < n; p++) {
            r[m - 1][p] = s.itemAt(p) == pattern.itemAt(m - 1) ? p : IMPOSSIBLE_END;
        }
        for (int j = m - 2; j >= 0; j--) {
            for (int p = 0; p < n; p++) {
                r[j][p] = IMPOSSIBLE_END;
                if (s.itemAt(p) != pattern.itemAt(j)) {
                    continue;
                }
                for (int q = p + 1; q <= Math.min(n - 1, p + step); q++) {
                    if (r[j + 1][q] != IMPOSSIBLE_END) {
                        r[j][p] = Math.min(r[j][p], r[j + 1][q]);
                    }
                }
            }
        }
        return r;
    }

    /** Whether a witness at indices (j, jNext) on positions (p, q) fits the span budget. */
    private static boolean fitsSpan(int[][] start, int[][] end, int j, int p, int jNext, int q,
                                    int spanMax) {
        int first = start[j][p];
        int last = end[jNext][q];
        return first != IMPOSSIBLE_START && last != IMPOSSIBLE_END
                && last - first + 1 <= spanMax;
    }

    private static boolean a1(QSequence s, java.util.Map<Integer, Integer> mult, int t, int step) {
        int seen = 0;
        for (int p = Math.max(0, t - step + 1); p <= t; p++) {
            if (mult.containsKey(s.itemAt(p))) {
                seen++;
            }
        }
        return seen >= 2;
    }

    private static boolean a2(QSequence s, java.util.Map<Integer, Integer> mult,
                              int t, int reach, int length) {
        int from = Math.max(0, t - reach + 1);
        int to = Math.min(length, t + reach);
        java.util.Map<Integer, Integer> have = new java.util.HashMap<>();
        for (int p = from; p < to; p++) {
            have.merge(s.itemAt(p), 1, Integer::sum);
        }
        for (var e : mult.entrySet()) {
            if (have.getOrDefault(e.getKey(), 0) < 2 * e.getValue()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Two disjoint step-witnesses straddling t; all pairs tested, not a greedy scan.
     * A witness counts only if it is <b>extendable</b> — the reachability tables say
     * a real occurrence can carry it. Without that test the predicate only asks
     * whether two items happen to match, which is far weaker.
     */
    private static boolean a3(QSequence s, Pattern pattern, int t, int step, int length,
                              int[][] start, int[][] end, int spanMax) {
        List<int[]> witnesses = new ArrayList<>();
        for (int j = 0; j < pattern.length(); j++) {
            if (pattern.itemAt(j) == s.itemAt(t)
                    && fitsSpan(start, end, j, t, j, t, spanMax)) {
                witnesses.add(new int[]{t, t});
                break;
            }
        }
        for (int p = Math.max(0, t - step + 1); p <= t; p++) {
            for (int q = t + 1; q <= Math.min(length - 1, p + step); q++) {
                for (int j = 0; j + 1 < pattern.length(); j++) {
                    if (pattern.itemAt(j) == s.itemAt(p) && pattern.itemAt(j + 1) == s.itemAt(q)
                            && fitsSpan(start, end, j, p, j + 1, q, spanMax)) {
                        witnesses.add(new int[]{p, q});
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < witnesses.size(); i++) {
            for (int k = i + 1; k < witnesses.size(); k++) {
                int[] a = witnesses.get(i);
                int[] b = witnesses.get(k);
                if (a[0] != b[0] && a[0] != b[1] && a[1] != b[0] && a[1] != b[1]) {
                    return true;
                }
            }
        }
        return false;
    }


    private ExactSelectionPolicy() {
    }
}
