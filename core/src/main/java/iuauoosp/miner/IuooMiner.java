// SPDX-License-Identifier: MIT
package iuauoosp.miner;

import iuauoosp.bound.CardinalityDrivenBound;
import iuauoosp.bound.NoAuubBound1;
import iuauoosp.bound.PrefixWeightBound;
import iuauoosp.bound.NoAuubBound2;
import iuauoosp.bound.UpperBound;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.measure.AverageUtility;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.Carrier;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.occurrence.PatternJoin;
import iuauoosp.select.AdaptiveExactSelector;
import iuauoosp.select.ExhaustiveSelector;
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.QueueTraversalSelector;
import iuauoosp.select.IntervalEarliestFinishSelector;
import iuauoosp.select.IntervalWeightedExactSelector;
import iuauoosp.select.IntervalLeftmostNoRetrySelector;
import iuauoosp.select.SequenceScanningSelector;
import iuauoosp.select.MaxWeightMatchingM2;
import iuauoosp.select.OccurrenceSelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosDP;
import iuauoosp.select.WmnosWindowDP;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Top-k mining of internal-utility average-utility non-overlapping sequential
 * patterns.
 *
 * <p>Search is a depth-first pattern growth over <b>carriers</b>: for each
 * candidate the miner holds, per sequence, every tuple whose items match the
 * pattern, whose gaps are valid and whose span is within maxSpan, with no span
 * lower bound. Carriers are prefix-closed, which buys three things at once. The
 * child carrier is obtained from the parent's by appending one position rather
 * than by re-enumerating. An empty carrier proves the entire subtree is empty,
 * making subtree pruning sound with no regime analysis. And the carrier is the
 * correct input for the upper bound, which needs quantities valid for every
 * extension rather than only for the pattern in hand.
 *
 * <p>The occurrences of the pattern itself are the carrier entries that also meet
 * the span lower bound, and only those enter the utility computation.
 *
 * <p>Depth-first rather than a worklist, so that only one carrier per level is
 * alive at a time instead of one per pending sibling.
 *
 * <p>Every configuration of the experiments — including the constructed
 * {@code HANP+IU-greedy} baseline — runs through this class with different flags,
 * so a measured difference cannot come from two different codebases.
 */
public final class IuooMiner {

    private final QDatabase db;
    private final MinerConfig config;
    private final Counters counters;
    private final PhaseTimer timer;

    private PositionDictionary dictionary;
    private PatternJoin join;

    /**
     * Leaf-level timing inside candidate generation, keyed by call site.
     *
     * <p>Deliberately not new {@link PhaseTimer.Phase} values. {@code PhaseTimer}
     * scopes each add their own elapsed time on close, so a scope opened inside
     * another is counted in both — {@code evaluate} called from threshold raising
     * lands in {@code TOPK_MAINTENANCE} and again in {@code CANDIDATE_GENERATION}.
     * The sites timed here are leaves: they contain no other timed region, so the
     * numbers are exclusive and can be summed without double counting.
     *
     * <p>Each entry is {@code {nanos, calls, itemsProcessed}}.
     */
    private final java.util.Map<String, long[]> candidateBreakdown = new java.util.LinkedHashMap<>();

    /**
     * Counters for sites hit once per search node. These use plain fields rather
     * than {@link #record}, whose map lookup on a String key would cost more than
     * the thing being measured at a third of a million calls — an instrument that
     * dominates its own measurement reports its own overhead.
     */
    private long sampleMemoryNanos;
    private long sampleMemoryCalls;
    private long searchOverheadNanos;
    private long searchOverheadCalls;

    private void record(String site, long startNanos, long processed) {
        long[] cell = candidateBreakdown.computeIfAbsent(site, k -> new long[3]);
        cell[0] += System.nanoTime() - startNanos;
        cell[1]++;
        cell[2] += processed;
    }

    /** Exclusive leaf timings inside candidate generation; see {@link #candidateBreakdown}. */
    public java.util.Map<String, Object> candidateGenerationBreakdown() {
        java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("cg_ms_sample_memory", sampleMemoryNanos / 1e6);
        row.put("cg_calls_sample_memory", sampleMemoryCalls);
        row.put("cg_ms_search_overhead", searchOverheadNanos / 1e6);
        row.put("cg_calls_search_overhead", searchOverheadCalls);
        for (var e : candidateBreakdown.entrySet()) {
            row.put("cg_ms_" + e.getKey(), e.getValue()[0] / 1e6);
            row.put("cg_calls_" + e.getKey(), e.getValue()[1]);
            row.put("cg_processed_" + e.getKey(), e.getValue()[2]);
        }
        return row;
    }
    private OccurrenceSelector selector;
    private OccurrenceSelector matchingFastPath;
    private final GreedyEarliestFinish greedyReference = new GreedyEarliestFinish();
    private UpperBound bound;
    private CardinalityDrivenBound cardinalitySource;
    private PrefixWeightBound prefixWeights;
    private AverageUtility measure;
    private TopKHeap heap;
    private int[] alphabet;

    public IuooMiner(QDatabase db, MinerConfig config, Counters counters, PhaseTimer timer) {
        this.db = db;
        this.config = config;
        this.counters = counters;
        this.timer = timer;
    }

    public TopKHeap mine() {
        try (var ignored = timer.enter(PhaseTimer.Phase.PREPROCESSING)) {
            dictionary = PositionDictionary.build(db);
            join = new PatternJoin(dictionary, config.constraints, config.usePositionDictionary, counters);
            join.useGlobalFeasibilityTest = config.useGlobalFeasibilityTest;
            join.useParentLinkOccurrences = config.useParentLinkOccurrences;
            selector = createSelector();
            matchingFastPath = createMatchingFastPath();
            bound = createBound();
            if (!bound.isSubtreeSafe()) {
                throw new IllegalStateException(
                        "Bound " + bound.name() + " is not safe for extensions, so pruning a "
                                + "subtree with it would discard genuine top-k patterns. It may be "
                                + "measured, never used to search.");
            }
            cardinalitySource = bound instanceof CardinalityDrivenBound b ? b : new NoAuubBound1(db);
            cardinalitySource.setAblationToggles(config.useBitsetLemmaA, config.usePrimitiveCountTable);
            prefixWeights = config.useIncrementalDp ? new PrefixWeightBound(db) : null;
            measure = new AverageUtility(config.normalization);
            heap = new TopKHeap(config.k);
            alphabet = computeAlphabet();
        }

        if (config.useThresholdRaising) {
            long t0 = System.nanoTime();
            try (var ignored = timer.enter(PhaseTimer.Phase.TOPK_MAINTENANCE)) {
                ThresholdRaiser.Outcome outcome = ThresholdRaiser.raise(
                        heap,
                        seedPatterns(),
                        LevelTwoSeeds.discover(db, config.constraints),
                        this::evaluate,
                        config.thresholdRaisingMaxPairs);
                counters.recordThresholdRaising(outcome);
            }
            // Wall clock of the whole raiser including the evaluations it drives.
            // The phase column is now exclusive, so it shows only the raiser's own
            // time; both are wanted, and reporting either alone misleads.
            record("threshold_raising_total", t0, 0);
        }

        for (int item : alphabet) {
            Pattern pattern = new Pattern(item);
            search(pattern, carrierFor(pattern, null, item), null, null, item);
        }
        return heap;
    }

    private void search(Pattern pattern,
                        Carrier carrier,
                        Carrier parentCarrier,
                        double[] parentWeight,
                        int appendedItem) {
        long nodeStart = System.nanoTime();
        long phaseAtEntry = timer.totalWallNanos();
        counters.addNodeVisited();
        long beforeSample = System.nanoTime();
        timer.sampleMemory();
        sampleMemoryNanos += System.nanoTime() - beforeSample;
        sampleMemoryCalls++;

        // The carrier is prefix-closed, so an empty carrier proves that no
        // extension of this pattern has any tuple either.
        if (carrier.isEmpty()) {
            return;
        }

        int[] cardinalities;
        double boundValue;
        double[] prefixWeight = null;
        try (var ignored = timer.enter(PhaseTimer.Phase.BOUND_EVALUATION)) {
            cardinalities = cardinalitySource.cardinalityPerSequence(pattern, carrier);
            boundValue = bound instanceof CardinalityDrivenBound b
                    ? b.boundFrom(pattern, carrier, cardinalities)
                    : bound.bound(pattern, carrier);
            if (prefixWeights != null) {
                prefixWeight = parentWeight == null
                        ? prefixWeights.seed(carrier)
                        : prefixWeights.extend(parentCarrier, parentWeight, carrier,
                                appendedItem, cardinalities);
            }
        }
        if (boundValue < heap.threshold()) {
            counters.addPruned();
            return;
        }

        Carrier occurrences = occurrencesOf(pattern, carrier);
        // The prefix bound covers this candidate only, not its descendants, so a
        // candidate it rejects still has its subtree explored.
        boolean worthSolving = !occurrences.isEmpty()
                && (prefixWeight == null
                    || PrefixWeightBound.averageUtility(prefixWeight, pattern.length()) >= heap.threshold());
        if (!worthSolving) {
            counters.addSkippedExactEvaluation();
        } else {
            double[] perSequenceUtility =
                    prefixWeights == null ? null : new double[occurrences.size()];
            Evaluation evaluation = evaluate(pattern, occurrences, perSequenceUtility);
            if (config.verifyBoundSafety) {
                counters.observeBound(boundValue, evaluation.averageUtility());
                if (prefixWeight != null) {
                    counters.observeBound(
                            PrefixWeightBound.averageUtility(prefixWeight, pattern.length()),
                            evaluation.averageUtility());
                }
            }
            if (config.candidateObserver != null) {
                config.candidateObserver.onEvaluated(pattern, carrier, cardinalities,
                        evaluation.averageUtility());
            }
            long t0 = System.nanoTime();
            try (var ignored = timer.enter(PhaseTimer.Phase.TOPK_MAINTENANCE)) {
                heap.offer(pattern, evaluation.averageUtility());
            }
            record("heap_offer", t0, 1);
            // The exact value replaces the derived bound only when occurrences
            // and carrier coincide; otherwise it is taken over a strict subset
            // and is not an upper bound on the carrier optimum.
            // Only valid when occurrences and carrier coincide, which is also
            // when the two are the same object and the arrays therefore align.
            //
            // And only when the selector is exact. The replacement is sound because
            // the optimum over the carrier bounds every extension through the
            // cut-the-last-position argument; a heuristic selector returns less than
            // that optimum, so its value put here can fall below the value of an
            // extension, and the prefix bound then skips a candidate that belongs in
            // the answer. A baseline selector keeps the derived bound instead.
            if (perSequenceUtility != null && selector.isExact()
                    && config.constraints.spanMin() <= pattern.length()) {
                prefixWeight = perSequenceUtility;
            }
        }

        if (pattern.length() >= config.maxPatternLength) {
            return;
        }
        // Everything in this method that is not inside a phase scope or a leaf
        // timer: the node bookkeeping, the emptiness test, the worthSolving
        // arithmetic and the extension loop's own allocation. Recursion time is
        // excluded because the callee accounts for itself.
        // Time this node spent outside every phase scope and every leaf timer:
        // node bookkeeping, the emptiness test, the worthSolving arithmetic. The
        // window ends before extensionItems, which has its own leaf timer, and
        // before the recursion, whose callees account for themselves. Phase time
        // accrued inside the window is subtracted using the timer's own running
        // total, which is what makes this a residual rather than a duplicate.
        long elapsed = System.nanoTime() - nodeStart;
        long inPhases = timer.totalWallNanos() - phaseAtEntry;
        searchOverheadNanos += elapsed - inPhases;
        searchOverheadCalls++;

        int[] extensions = extensionItems(carrier);
        for (int item : extensions) {
            Pattern extension = pattern.extend(item);
            search(extension, carrierFor(extension, carrier, item), carrier, prefixWeight, item);
        }
    }

    /**
     * Carrier of {@code pattern}. With pattern join enabled it is built from the
     * parent's carrier by appending one position; otherwise it is re-enumerated
     * from scratch under the constraints with the span lower bound dropped, which
     * is the same object reached by a slower route. The two arms must produce the
     * same top-k set, and the ablation asserts that by comparing checksums.
     */
    private Carrier carrierFor(Pattern pattern, Carrier parentCarrier, int appendedItem) {
        try (var ignored = timer.enter(PhaseTimer.Phase.CANDIDATE_GENERATION)) {
            double externalUtility = db.externalUtility(appendedItem);
            Carrier.Builder builder = new Carrier.Builder();

            if (config.usePatternJoin) {
                if (parentCarrier == null) {
                    // Only the sequences that hold the item, straight from the index;
                    // scanning every sequence for every item is what made a real
                    // alphabet impossible.
                    for (int sequenceId : dictionary.sequencesContaining(appendedItem)) {
                        QSequence s = db.sequences().get(sequenceId);
                        long t0 = System.nanoTime();
                        var seeded = join.seed(appendedItem, s, externalUtility);
                        record("carrier_seed", t0, seeded.size());
                        builder.add(sequenceId, seeded);
                    }
                } else if (config.useCarrierIndexIntersection) {
                    joinOverIntersection(parentCarrier, appendedItem, externalUtility, builder);
                } else {
                    // Pre-an earlier scenario: visit every sequence of the parent carrier, including
                    // those that cannot contain the appended item. Kept as an
                    // ablation arm so the intersection can be A/B'd in one JVM.
                    for (int i = 0; i < parentCarrier.size(); i++) {
                        int sequenceId = parentCarrier.sequenceId(i);
                        QSequence s = db.sequences().get(sequenceId);
                        long t0 = System.nanoTime();
                        List<Occurrence> parentOccurrences = parentCarrier.occurrences(i);
                        List<Occurrence> joined =
                                join.join(parentOccurrences, appendedItem, s, externalUtility);
                        record("carrier_join", t0, parentOccurrences.size());
                        builder.add(sequenceId, joined);
                    }
                }
                return builder.build();
            }

            OccurrenceEnumerator enumerator = new OccurrenceEnumerator(
                    dictionary, config.constraints.withoutMinSpan(),
                    config.usePositionDictionary, counters);
            for (QSequence s : db.sequences()) {
                builder.add(s.sequenceId(), enumerator.enumerate(pattern, s));
            }
            return builder.build();
        }
    }

    /**
     * Joins the parent carrier with one appended item, visiting only the sequences
     * that can possibly contribute.
     *
     * <h2>Why the intersection</h2>
     * The straightforward loop walks every sequence of the parent carrier and joins
     * it against the appended item. an earlier scenario measured what that costs: on
     * {@code Yoochoose} it made 43.2 million join calls of which <b>42.9 million,
     * 99.3%, returned nothing</b>, because the sequence simply does not contain the
     * item. Each individual join was already down to 40 nanoseconds; the cost was
     * entirely in how many were made. That is a data-organisation problem, not an
     * algorithmic one, and the index that fixes it already existed and was already
     * used one level up, at the seed.
     *
     * <p>Both id lists are ascending — the carrier is built in the order of a
     * previous ascending list, and {@link PositionDictionary#sequencesContaining}
     * documents its own order — so the intersection is a linear merge.
     *
     * <h2>Why the result cannot change</h2>
     * {@code Carrier.Builder.add} already discards an empty occurrence list, so
     * every call skipped here would have contributed nothing to the carrier. The
     * carrier built is therefore identical element by element, not merely equal in
     * checksum. The ablation still asserts the checksum, because an argument that a
     * change is safe is not the same as evidence that it was.
     */
    private void joinOverIntersection(Carrier parentCarrier, int appendedItem,
                                      double externalUtility, Carrier.Builder builder) {
        int[] withItem = dictionary.sequencesContaining(appendedItem);
        int i = 0;
        int j = 0;
        while (i < parentCarrier.size() && j < withItem.length) {
            int carrierId = parentCarrier.sequenceId(i);
            int itemId = withItem[j];
            if (carrierId < itemId) {
                i++;
            } else if (carrierId > itemId) {
                j++;
            } else {
                QSequence s = db.sequences().get(carrierId);
                long t0 = System.nanoTime();
                List<Occurrence> parentOccurrences = parentCarrier.occurrences(i);
                List<Occurrence> joined =
                        join.join(parentOccurrences, appendedItem, s, externalUtility);
                record("carrier_join", t0, parentOccurrences.size());
                record(joined.isEmpty() ? "carrier_join_empty" : "carrier_join_nonempty",
                        t0, joined.size());
                builder.add(carrierId, joined);
                i++;
                j++;
            }
        }
    }

    /**
     * Items worth extending by. Any other item yields an empty carrier and an
     * immediately discarded subtree, so restricting to these changes nothing
     * except how much work is wasted. On a large alphabet that is the difference
     * between a feasible search and an impossible one.
     */
    private int[] extensionItems(Carrier carrier) {
        if (!config.restrictExtensionsToReachable) {
            return alphabet;
        }
        long t0 = System.nanoTime();
        TreeSet<Integer> reachable = new TreeSet<>();
        long scanned = 0;
        for (int i = 0; i < carrier.size(); i++) {
            scanned += carrier.occurrences(i).size();
            join.collectReachableItems(carrier.occurrences(i),
                    db.sequences().get(carrier.sequenceId(i)), reachable);
        }
        record("extension_items", t0, scanned);
        int[] out = new int[reachable.size()];
        int i = 0;
        for (int item : reachable) {
            out[i++] = item;
        }
        return out;
    }

    private Carrier occurrencesOf(Pattern pattern, Carrier carrier) {
        if (config.constraints.spanMin() <= pattern.length()) {
            return carrier;
        }
        Carrier.Builder builder = new Carrier.Builder();
        for (int i = 0; i < carrier.size(); i++) {
            long t0 = System.nanoTime();
            var filtered = join.applyMinSpan(carrier.occurrences(i), pattern.length());
            record("min_span_filter", t0, carrier.occurrences(i).size());
            builder.add(carrier.sequenceId(i), filtered);
        }
        return builder.build();
    }

    /**
     * Ascending positions of one sequence holding an item of the pattern: what a
     * scanning selector visits. Positions holding no pattern item change nothing
     * in a traversal, so leaving them out gives the same answer at the cost of the
     * positions that matter only. Read from the position dictionary when this
     * configuration uses it, and by scanning otherwise, as everywhere else.
     */
    private int[] scanPositions(Pattern pattern, int sequenceId) {
        int[] distinct = java.util.Arrays.stream(pattern.itemsView()).distinct().toArray();
        int[][] lists = new int[distinct.length][];
        int total = 0;
        for (int d = 0; d < distinct.length; d++) {
            lists[d] = config.usePositionDictionary
                    ? dictionary.positions(distinct[d], sequenceId)
                    : PositionDictionary.rescan(db.sequences().get(sequenceId), distinct[d]);
            total += lists[d].length;
        }
        int[] merged = new int[total];
        int n = 0;
        for (int[] list : lists) {
            System.arraycopy(list, 0, merged, n, list.length);
            n += list.length;
        }
        java.util.Arrays.sort(merged);
        return merged;
    }

    /** Exact average utility of one pattern, built from its own prefix chain. */
    public Evaluation evaluate(Pattern pattern) {
        Carrier carrier = carrierFor(new Pattern(pattern.itemAt(0)), null, pattern.itemAt(0));
        for (int j = 1; j < pattern.length(); j++) {
            int[] prefix = new int[j + 1];
            System.arraycopy(pattern.itemsView(), 0, prefix, 0, j + 1);
            carrier = carrierFor(new Pattern(prefix), carrier, pattern.itemAt(j));
        }
        return evaluate(pattern, occurrencesOf(pattern, carrier), null);
    }

    private Evaluation evaluate(Pattern pattern,
                                Carrier perSequence,
                                double[] perSequenceUtilityOut) {
        counters.addCandidate();
        double totalUtility = 0;
        long totalSelected = 0;
        OccurrenceSelector active = selectorFor(pattern);
        try (var ignored = timer.enter(PhaseTimer.Phase.OCCURRENCE_SELECTION)) {
            for (int i = 0; i < perSequence.size(); i++) {
                List<Occurrence> occurrences = perSequence.occurrences(i);
                counters.addSelectorCall();
                SelectionResult result = active instanceof SequenceScanningSelector scanning
                        ? scanning.select(db.sequences().get(perSequence.sequenceId(i)), pattern,
                                scanPositions(pattern, perSequence.sequenceId(i)),
                                occurrences, config.countCrossingPairs)
                        : active.select(occurrences, config.countCrossingPairs);
                counters.observeCrossingPairs(result.crossingCompatiblePairs());
                totalUtility += result.totalUtility();
                totalSelected += result.selectedCount();
                if (perSequenceUtilityOut != null) {
                    perSequenceUtilityOut[i] = result.totalUtility();
                }

                if (config.compareAgainstGreedy
                        && config.selector != MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH) {
                    SelectionResult greedy = greedyReference.select(occurrences, false);
                    counters.observeSelectorGapAgainstGreedy(result.totalUtility(), greedy.totalUtility());
                }
            }
        }
        return new Evaluation(measure.value(pattern, totalUtility, totalSelected), totalUtility, totalSelected);
    }

    public record Evaluation(double averageUtility, double totalUtility, long selectedOccurrences) {
    }

    /**
     * Route counts, when the configured selector is the adaptive one.
     *
     * <p>Empty for every other selector rather than zero-filled: a table of zeros
     * would read as "the cheap routes never fired" when the truth is that they
     * were never available.
     */
    public java.util.Map<String, Long> selectorRouteCounts() {
        if (!(selector instanceof AdaptiveExactSelector adaptive)) {
            return java.util.Map.of();
        }
        java.util.Map<String, Long> counts = new java.util.LinkedHashMap<>();
        for (AdaptiveExactSelector.Route route : AdaptiveExactSelector.Route.values()) {
            counts.put(route.name(), adaptive.routeCount(route));
        }
        return counts;
    }

    private int[] computeAlphabet() {
        TreeSet<Integer> items = new TreeSet<>();
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                items.add(s.itemAt(p));
            }
        }
        int[] out = new int[items.size()];
        int i = 0;
        for (int item : items) {
            out[i++] = item;
        }
        return out;
    }

    private List<Pattern> seedPatterns() {
        List<Pattern> seeds = new ArrayList<>(alphabet.length);
        for (int item : alphabet) {
            seeds.add(new Pattern(item));
        }
        return seeds;
    }

    /**
     * The matching fast path is exact and therefore result-preserving, but it
     * only applies to length-two patterns, and only when the configured selector
     * is itself exact. Substituting it under an approximate selector would turn a
     * baseline into something the baseline is not.
     */
    private OccurrenceSelector selectorFor(Pattern pattern) {
        if (matchingFastPath != null && pattern.length() == 2) {
            return matchingFastPath;
        }
        return selector;
    }

    private OccurrenceSelector createMatchingFastPath() {
        if (!config.useMatchingFastPath
                || !selector.isExact()
                || config.constraints.spanMax() < config.matchingFastPathMinSpan) {
            return null;
        }
        return new MaxWeightMatchingM2(selector);
    }

    private OccurrenceSelector createSelector() {
        return switch (config.selector) {
            case WINDOW_DP -> {
                WmnosWindowDP dp = new WmnosWindowDP(config.constraints);
                yield config.windowObserver == null ? dp : dp.observingWindows(config.windowObserver);
            }
            case ENDPOINT_DP -> new WmnosDP();
            case GREEDY_EARLIEST_FINISH -> new GreedyEarliestFinish();
            case QUEUE_TRAVERSAL -> new QueueTraversalSelector(config.constraints);
            case INTERVAL_EARLIEST_FINISH -> new IntervalEarliestFinishSelector();
            case INTERVAL_EXACT_WEIGHTED -> new IntervalWeightedExactSelector();
            case INTERVAL_LEFTMOST_NO_RETRY -> new IntervalLeftmostNoRetrySelector(config.constraints);
            case EXHAUSTIVE_ORACLE -> new ExhaustiveSelector();
            case NONOVERLAPPING -> {
                // The upper bounds of this project are proved safe for the one-off
                // condition. Under the non-overlapping relation the true value is
                // larger, so those bounds can fall below it and prune a pattern
                // that belongs in the answer. The arm would then look better than
                // it is, in exactly the direction the comparison is testing, and
                // nothing in the output would say so. Refuse instead.
                if (config.bound != MinerConfig.BoundKind.NONE) {
                    throw new IllegalStateException(
                            "selector=NONOVERLAPPING requires bound=NONE. The NO-auub bounds "
                                    + "are safe for the one-off condition only; under the "
                                    + "non-overlapping relation the value they bound is larger, "
                                    + "so pruning with them silently drops patterns from this arm.");
                }
                yield new iuauoosp.select.NonOverlappingSelector(config.constraints);
            }
            case ADAPTIVE -> {
                WmnosWindowDP dp = new WmnosWindowDP(config.constraints);
                OccurrenceSelector inner =
                        config.windowObserver == null ? dp : dp.observingWindows(config.windowObserver);
                yield new AdaptiveExactSelector(config.constraints, inner);
            }
        };
    }

    private UpperBound createBound() {
        if (config.boundOverride != null) {
            return config.boundOverride;
        }
        var refinements = config.lemmaAEndpointsOnly
                ? iuauoosp.bound.CardinalityBound.ENDPOINTS_ONLY
                : iuauoosp.bound.CardinalityBound.ALL;
        return switch (config.bound) {
            case CANDIDATE_2 -> new NoAuubBound2(db, refinements);
            case CANDIDATE_1 -> new NoAuubBound1(db, refinements);
            case NONE -> UpperBound.disabled();
        };
    }
}
