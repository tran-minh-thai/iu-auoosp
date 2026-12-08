// SPDX-License-Identifier: MIT
package iuauoosp.miner;

import iuauoosp.measure.AverageUtility;
import iuauoosp.model.Constraints;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every knob of one run, in one place.
 *
 * <p>Flags are split into two groups on purpose, and the split is the reason
 * the ablation table means anything:
 *
 * <ul>
 *   <li><b>Result-preserving flags</b> ({@code bound},
 *       {@code usePositionDictionary}, {@code useThresholdRaising},
 *       {@code useIncrementalDp}, {@code usePatternJoin},
 *       {@code useMatchingFastPath}) may only change how long the search takes.
 *       Turning any of them off must leave the top-k set bit-identical, and
 *       {@link #resultPreservingOnly()} exists so the runner can assert that.</li>
 *   <li><b>Result-changing options</b> ({@code selector},
 *       {@code normalization}, {@code quantitiesForcedToOne}) produce a
 *       different answer. They belong to the method-comparison table and must
 *       never appear in the ablation table.</li>
 * </ul>
 *
 * <p>{@link #asRow()} is what lands in every raw result row, so a run can
 * always be reconstructed from its own output.
 */
public final class MinerConfig {

    public enum SelectorKind {
        /** Exact under bounded span; the algorithm of the paper. */
        WINDOW_DP,
        /** Exact only when gapMax == 0; a heuristic lower bound otherwise. */
        ENDPOINT_DP,
        /** Never exact once occurrence utilities differ; the rule of the counting-based line. */
        GREEDY_EARLIEST_FINISH,
        /**
         * The left-to-right queue traversal of HAOP-Miner's support routine,
         * extended with gap and span admission; see {@code QueueTraversalSelector}.
         * One-off like the exact selector, never above it, and blind to utility, so
         * it is a baseline selection rule and belongs to a method comparison.
         */
        QUEUE_TRAVERSAL,
        /**
         * Earliest-finish selection of interval-disjoint occurrences, the occurrence
         * set BHAN-Miner defines; see {@code IntervalEarliestFinishSelector}. Feasible
         * under one-off, never above the exact selector, blind to utility.
         */
        INTERVAL_EARLIEST_FINISH,
        /**
         * Exact weighted interval scheduling: the optimum of the interval-disjoint
         * relation; see {@code IntervalWeightedExactSelector}. Feasible under one-off,
         * never above the exact selector, never below the greedy interval selector.
         */
        INTERVAL_EXACT_WEIGHTED,
        /**
         * The support procedure BHAN-Miner publishes (leftmost placement, no retry,
         * stop at the first failure), extended with span admission; see
         * {@code IntervalLeftmostNoRetrySelector}. Never above the definition above.
         */
        INTERVAL_LEFTMOST_NO_RETRY,
        /**
         * Optimum under the NON-OVERLAPPING relation of the NOSEP line, where a
         * position may be reused at a different pattern index. This is a
         * different problem, not a different algorithm for the same one, so it
         * belongs to a method comparison and never to an ablation. Exact only
         * for contiguous occurrences or small instances; it refuses elsewhere.
         */
        NONOVERLAPPING,
        /** Exponential reference used to certify the others. */
        EXHAUSTIVE_ORACLE,
        /**
         * Routes each instance to the cheapest solver exact on it. Returns the
         * same answer as {@link #WINDOW_DP} by construction, so switching to it
         * changes running time only — it belongs to the ablation table, not to
         * the method comparison, and the runner asserts checksum equality.
         */
        ADAPTIVE
    }

    /**
     * Which upper bound prunes the search: none, Candidate 1, or Candidate 2.
     *
     * <p>This was two independent booleans, {@code useBound1} and
     * {@code useBound2}, and they were never independent — {@code useBound2}
     * shadowed the other one entirely, so switching {@code useBound1} off while
     * Candidate 2 was selected did nothing at all. That is worse than a useless
     * flag: an earlier scenario would have printed a {@code bound1} row at 1.00x, which reads as
     * "the bound does not matter" rather than "this arm measured nothing". The
     * choice is one three-way selection and is now spelled as one.
     *
     * <p>Candidate 2 is the default since an earlier scenario measured it winning in all seven
     * configurations — 4 to 16 percent faster, 6 to 14 percent fewer candidates,
     * and never a loss. It dominates Candidate 1 by construction, so this is a
     * strict tightening rather than a different trade-off.
     */
    public enum BoundKind {
        /** No pruning at all. Used by the bound-tightness scenario, which needs
         *  to observe every candidate rather than the survivors. */
        NONE,
        /** {@code Σ_i cardBound(P, S_i) × pmu(S_i)}. */
        CANDIDATE_1,
        /** {@code Σ_i T_i(cardBound × |P|) / |P|}; dominates Candidate 1. */
        CANDIDATE_2
    }

    public int k = 20;
    public Constraints constraints = new Constraints(0, 2, 2, 4);

    // Result-preserving flags.
    public BoundKind bound = BoundKind.CANDIDATE_2;
    public boolean usePositionDictionary = true;
    /**
     * Raise the top-k threshold from length-one and length-two seeds before the
     * search proper.
     *
     * <p><b>Off by default since an earlier scenario.</b> Adopted from TKUS/TKAUS, where it is
     * sound: those methods have no strong upper bound for a non-overlapping
     * constraint, so a high starting threshold is the main source of pruning.
     * Here the NO-auub bound already prunes 99% of nodes, and the raiser's cost —
     * a sweep of the level-two space — is not repaid.
     *
     * <p>Measured over 9 datasets x k in {10, 20, 50, 100}: turning it off is
     * faster in <b>33 of 36</b> configurations, median ratio 0.902, best 0.775.
     * The top-k set is identical in <b>36 of 36</b>, so this is a running-time
     * flag and belongs in the ablation table, not the method comparison.
     *
     * <p>The three exceptions are all at k = 10 on four-letter alphabets — COV
     * 1.170, VIRUS2 1.060, VIRUS1 1.050 — where the level-two space is 16 pairs
     * and the sweep is nearly free. Deliberately <b>not</b> turned into a
     * conditional default: three cells out of thirty-six is a rule fitted to
     * noise, and this project already shipped one threshold calibrated that way
     * ({@code matchingFastPathMinSpan}, wrong because its sweep pinned
     * gapMax = spanMax). The flag stays, so anyone mining a tiny alphabet at a
     * tiny k can switch it on and measure.
     *
     * <p>On both real quantitative datasets it loses at every k tried.
     */
    public boolean useThresholdRaising = false;
    public boolean useIncrementalDp = true;
    /**
     * Build each candidate's carrier from its parent's instead of re-enumerating
     * it. Both routes produce the same carrier, so this moves work only.
     */
    public boolean usePatternJoin = true;
    /**
     * Hard cap on how many length-two patterns the threshold-raising pass scores.
     * Raising stops earlier on its own once the threshold reaches the next
     * pair's upper bound; this only guards the case where that never happens.
     * Seeding fewer pairs can only leave the heap lower, never lose a pattern.
     */
    public int thresholdRaisingMaxPairs = 1000;
    /**
     * Extend only by items the carrier can actually reach, instead of by every
     * symbol of the alphabet. An unreachable item produces an empty carrier and
     * an immediately discarded subtree, so this changes nothing except how much
     * work is wasted — but on a sixteen-thousand-item alphabet it is the
     * difference between a feasible search and an impossible one, so it is worth
     * being able to switch off and compare.
     */
    /**
     * Compute Lemma A from the first and last coordinate only. Sound, so the top-k
     * set is unchanged; weaker, so the search visits more nodes. See
     * {@link iuauoosp.bound.CardinalityBound.Refinement#COORDINATE_DISTINCT_ENDPOINTS}.
     */
    public boolean lemmaAEndpointsOnly = false;
    /**
     * Reject a join whose appended item has no position in the window any parent
     * can reach, using one binary search on the position index.
     *
     * <p><b>On by default since an earlier scenario.</b> Result-preserving: the test is a
     * necessary condition, so it can only skip joins that were going to be empty.
     *
     * <p>The evidence is a <b>sign test</b>, not a timing: over 9 datasets x k in
     * {10, 20, 50, 100} it is faster in 30 of 36 configurations, p = 0.00007.
     * Per-cell timings are not used, because they cannot be: three same-JVM
     * five-repetition measurements of one cell (Yoochoose, k = 50) returned 0.82,
     * 0.99 and 1.04, the first of them with the protocol's own separation test
     * reporting "separated beyond noise". Below about 10% this harness resolves
     * direction across many configurations, and nothing else.
     */
    public boolean useGlobalFeasibilityTest = true;
    /** an earlier scenario; result-preserving because an empty join contributes nothing anyway. */
    public boolean useCarrierIndexIntersection = true;
    /** an earlier scenario; result-preserving, a different way to count the same distinct positions. */
    public boolean useBitsetLemmaA = true;
    /** an earlier scenario; result-preserving, the same counts in a table that does not box. */
    public boolean usePrimitiveCountTable = true;
    /**
     * Build occurrences as parent links instead of copied tuples.
     *
     * <p><b>Off: not established.</b> Result-preserving, and the sign test over
     * the same 36 configurations gives 23 of 36 faster, p = 0.133 — consistent
     * with no effect. Both earlier verdicts on it, the rejection and the later
     * reinstatement, were read off measurements too noisy to support either.
     */
    public boolean useParentLinkOccurrences = false;
    public boolean restrictExtensionsToReachable = true;
    /**
     * Maximum weight matching for length-two candidates. Exact, like the
     * selector it replaces, so switching it changes running time only.
     * It is suppressed automatically when the configured selector is not exact,
     * because substituting an exact solver inside an approximate baseline would
     * silently change what that baseline measures.
     *
     * <p><b>Off by default since an earlier scenario.</b> It was on, behind a span threshold of
     * 8, and an earlier scenario measured it losing in all seven real configurations tried — by
     * 6% on {@code baby} and by a factor of 4.3 on {@code DNA1}. The cause is a
     * calibration mistake in the sweep that set the threshold: that sweep held
     * {@code gapMax = spanMax} so the gap constraint would not bind, which is
     * not a neutral choice but the most hostile one to the dynamic program.
     * With gaps wide open the occurrences of a window spread across all of it,
     * so the tracked-position count b approaches the span and the 2^b term
     * explodes. Every real configuration uses a narrow gap, b stays small, and
     * the dynamic program beats the flow network by one to two orders of
     * magnitude — 38x to 78x on the length-two patterns of {@code DNA1}.
     *
     * <p>Re-measured under gap[0,2] the crossover sits at span 12, not 8, and it
     * moves again with the occurrence count. A single scalar threshold on span
     * cannot express a crossover that depends on span, gap and list length at
     * once, so the flag is opt-in and its crossover is a swept parameter of
     * Which is what the design asked for in the first place.
     */
    public boolean useMatchingFastPath = false;
    /**
     * Span at or above which the length-two level switches to matching, once
     * {@link #useMatchingFastPath} is opted into.
     *
     * <p>Both routes are exact, so this only moves work between two correct
     * algorithms and can never change a result. The value is calibrated under
     * gap[0,2], the regime the experiments actually run in; under wide-open gaps
     * the crossover is lower, and on long occurrence lists it is higher.
     */
    public int matchingFastPathMinSpan = 12;

    // Result-changing options.
    public SelectorKind selector = SelectorKind.WINDOW_DP;
    public AverageUtility.Normalization normalization = AverageUtility.Normalization.BY_PATTERN_LENGTH;
    public boolean quantitiesForcedToOne = false;

    /**
     * Called for every candidate the search evaluates exactly, with the carrier
     * and the cardinality bounds already computed.
     *
     * <p>It exists so the bound-tightness scenario can measure the candidates the
     * search actually visits rather than a separately enumerated population. A
     * second traversal written for measurement would be a second place for the
     * search order to drift, and the whole point is to characterise this search.
     */
    public interface CandidateObserver {
        void onEvaluated(iuauoosp.model.Pattern pattern,
                         iuauoosp.occurrence.Carrier carrier,
                         int[] cardinalities,
                         double exactAverageUtility);
    }

    public CandidateObserver candidateObserver = null;

    /**
     * Receives the tracked-position count of every window the exact selector
     * builds. Off by default; it exists so the paper can report the b that
     * the exactness theorem's cost actually depends on, measured on the candidates this
     * search visits rather than on a separately enumerated population.
     */
    public iuauoosp.select.WmnosWindowDP.WindowObserver windowObserver = null;

    /**
     * Use this exact bound instead of the one the flags would select.
     *
     * <p>Needed because a flag can only name a bound, not configure one: the
     * bound-tightness scenario has to prune with Candidate 1 restricted to Lemma
     * B, and without this the run silently used the full Candidate 1 while the
     * table said otherwise. A row that measures something other than its label is
     * worse than a missing row.
     */
    public iuauoosp.bound.UpperBound boundOverride = null;

    // Instrumentation switches. Costly, so off outside the probe scenario.
    public boolean countCrossingPairs = false;
    public boolean compareAgainstGreedy = false;
    public boolean verifyBoundSafety = false;

    // Protocol fields, carried into every row.
    public long seed = 20260807L;
    public int repetition = 0;
    public int maxPatternLength = 10;
    public long timeLimitSeconds = 3600;

    /** True when this configuration differs from the reference only in timing behaviour. */
    public boolean resultPreservingOnly(MinerConfig reference) {
        return selector == reference.selector
                && normalization == reference.normalization
                && quantitiesForcedToOne == reference.quantitiesForcedToOne
                && k == reference.k
                && constraints.equals(reference.constraints);
    }

    public Map<String, Object> asRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("k", k);
        row.put("gap_min", constraints.gapMin());
        row.put("gap_max", constraints.gapMax());
        row.put("span_min", constraints.spanMin());
        row.put("span_max", constraints.spanMax());
        row.put("selector", selector.name());
        row.put("normalization", normalization.name());
        row.put("quantities_forced_to_one", quantitiesForcedToOne);
        row.put("bound", bound.name());
        row.put("use_position_dictionary", usePositionDictionary);
        row.put("use_threshold_raising", useThresholdRaising);
        row.put("use_incremental_dp", useIncrementalDp);
        row.put("use_pattern_join", usePatternJoin);
        row.put("threshold_raising_max_pairs", thresholdRaisingMaxPairs);
        row.put("restrict_extensions_to_reachable", restrictExtensionsToReachable);
        row.put("use_matching_fast_path", useMatchingFastPath);
        row.put("matching_fast_path_min_span", matchingFastPathMinSpan);
        row.put("max_pattern_length", maxPatternLength);
        row.put("seed", seed);
        row.put("repetition", repetition);
        row.put("time_limit_seconds", timeLimitSeconds);
        return row;
    }

    public MinerConfig copy() {
        MinerConfig c = new MinerConfig();
        c.k = k;
        c.constraints = constraints;
        c.bound = bound;
        c.usePositionDictionary = usePositionDictionary;
        c.useThresholdRaising = useThresholdRaising;
        c.useIncrementalDp = useIncrementalDp;
        c.usePatternJoin = usePatternJoin;
        c.thresholdRaisingMaxPairs = thresholdRaisingMaxPairs;
        c.restrictExtensionsToReachable = restrictExtensionsToReachable;
        c.candidateObserver = candidateObserver;
        c.windowObserver = windowObserver;
        c.boundOverride = boundOverride;
        c.useMatchingFastPath = useMatchingFastPath;
        c.matchingFastPathMinSpan = matchingFastPathMinSpan;
        c.selector = selector;
        c.lemmaAEndpointsOnly = lemmaAEndpointsOnly;
        c.useGlobalFeasibilityTest = useGlobalFeasibilityTest;
        c.useCarrierIndexIntersection = useCarrierIndexIntersection;
        c.useBitsetLemmaA = useBitsetLemmaA;
        c.usePrimitiveCountTable = usePrimitiveCountTable;
        c.useParentLinkOccurrences = useParentLinkOccurrences;
        c.normalization = normalization;
        c.quantitiesForcedToOne = quantitiesForcedToOne;
        c.countCrossingPairs = countCrossingPairs;
        c.compareAgainstGreedy = compareAgainstGreedy;
        c.verifyBoundSafety = verifyBoundSafety;
        c.seed = seed;
        c.repetition = repetition;
        c.maxPatternLength = maxPatternLength;
        c.timeLimitSeconds = timeLimitSeconds;
        return c;
    }
}
