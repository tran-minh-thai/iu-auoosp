// SPDX-License-Identifier: MIT
package iuauoosp.occurrence;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Builds the occurrence list of an extended pattern from that of its parent,
 * instead of re-enumerating the extension from scratch.
 *
 * <h2>What is carried, and why it is not the occurrence list</h2>
 *
 * <p>The obvious design carries the occurrences of P and appends one position.
 * It is wrong. Appending to occurrences of P finds every occurrence of P·x only
 * if the length-m prefix of every occurrence of P·x is itself an occurrence of
 * P. Gap constraints survive truncation and the span upper bound only shrinks,
 * but the span <em>lower</em> bound does not: a prefix can be too short to meet
 * minSpan while the full occurrence meets it comfortably. Whenever
 * {@code minSpan > m} the join would then silently miss occurrences, and a miner
 * built on it would silently miss patterns.
 *
 * <p>What is carried instead is the <b>carrier</b>: every tuple whose items match
 * the pattern, whose gaps are valid, and whose span is at most maxSpan — with no
 * minSpan condition at all. The carrier is prefix-closed by construction, since
 * truncating a tuple preserves gaps and can only shrink the span. The join is
 * therefore complete for every parameter setting, with no guard and no regime
 * analysis.
 *
 * <p>The occurrences of a pattern are recovered by filtering the carrier through
 * {@link #applyMinSpan}. Two further consequences are used elsewhere: an empty
 * carrier proves the whole subtree is empty, which makes subtree pruning sound;
 * and the carrier, being prefix-closed, is the correct input for the upper bound,
 * which needs quantities that hold for every extension rather than only for the
 * pattern at hand.
 */
public final class PatternJoin {

    /**
     * Tuple order of the enumerator: a left-to-right DFS over positions emits
     * tuples in lexicographic order on the position array. Tuples compared here
     * always share a length, so no prefix case can arise.
     */
    // Compares through the parent chain rather than through positions(), so that
    // sorting a group does not materialise every tuple in the carrier and undo the
    // representation change.
    private static final Comparator<Occurrence> LEXICOGRAPHIC =
            Occurrence::compareLexicographically;

    private final PositionDictionary dictionary;
    private final Constraints constraints;
    private final boolean usePositionDictionary;
    private final Counters counters;
    /** ablation arm: global feasibility test on the position index before joining. */
    public boolean useGlobalFeasibilityTest;
    /** ablation arm: build occurrences as parent links instead of copied tuples. */
    public boolean useParentLinkOccurrences;

    public PatternJoin(PositionDictionary dictionary,
                       Constraints constraints,
                       boolean usePositionDictionary,
                       Counters counters) {
        this.dictionary = dictionary;
        this.constraints = constraints;
        this.usePositionDictionary = usePositionDictionary;
        this.counters = counters;
    }

    /** Carrier of a single-item pattern: every position holding that item. */
    public List<Occurrence> seed(int item, QSequence sequence, double externalUtility) {
        int[] positions = positionsOf(item, sequence);
        List<Occurrence> carrier = new ArrayList<>(positions.length);
        for (int p : positions) {
            carrier.add(new Occurrence(new int[]{p}, externalUtility * sequence.quantityAt(p)));
        }
        counters.addOccurrencesEnumerated(carrier.size());
        return carrier;
    }

    /**
     * Carrier of P·x from the carrier of P. Each parent tuple is extended by every
     * position holding {@code item} that satisfies the gap window and keeps the
     * span within maxSpan. Utilities are accumulated rather than recomputed.
     *
     * <p>The result is sorted by end position, which is the order every
     * occurrence selector expects.
     */
    public List<Occurrence> join(List<Occurrence> parentCarrier,
                                 int item,
                                 QSequence sequence,
                                 double externalUtility) {
        if (parentCarrier.isEmpty()) {
            return List.of();
        }
        int[] positions = positionsOf(item, sequence);
        if (positions.length == 0) {
            return List.of();
        }

        if (useGlobalFeasibilityTest) {
            // An appended position p extends some parent only if it lies in
            // [minEnd + 1 + gapMin, maxEnd + 1 + gapMax]; parents are ordered by
            // end, so one binary search on the position index rejects a join that
            // cannot produce anything. Sound, and re-armed here as an ablation
            // flag so the earlier verdict can be re-measured inside one JVM.
            int minEnd = parentCarrier.get(0).end();
            int maxEnd = parentCarrier.get(parentCarrier.size() - 1).end();
            long lowest = (long) minEnd + 1 + constraints.gapMin();
            long highest = (long) maxEnd + 1 + constraints.gapMax();
            int first = lowerBound(positions, lowest);
            if (first == positions.length || positions[first] > highest) {
                return List.of();
            }
        }

        // MEASURED AND REJECTED : a global emptiness test before
        // building parentEnds. An appended position p extends some parent only if
        // p lies in [minEnd + 1 + gapMin, maxEnd + 1 + gapMax], so one binary search
        // on the position index rejects a join that cannot produce anything. The
        // test is sound but far too weak to be worth its cost: that interval spans
        // from the first parent's end to the last one's, so on a real sequence
        // almost every position of the item falls inside it. The joins that come
        // back empty do so because each individual window [p-1-gapMax, p-1-gapMin]
        // is empty, not because the union is. Measured: OnlineRetail 4126 -> 4864 ms
        // and Yoochoose 1190 -> 1361 ms, both beyond noise, with the empty-join
        // share unchanged at 83.1% and 65.8%.
        //
        // The conclusion is that the per-position binary searches below already use
        // the position index as well as it can be used, and the residual empty joins
        // are not reachable by a cheaper necessary condition on the same data.

        // Driven by the appended position rather than by the parent tuple, so
        // that the output comes out already ordered by end position. Sorting the
        // result at every level instead costs more than the join saves: measured
        // on a comparator sort the join was no faster than re-enumerating.
        int[] parentEnds = new int[parentCarrier.size()];
        for (int i = 0; i < parentEnds.length; i++) {
            parentEnds[i] = parentCarrier.get(i).end();
        }

        List<Occurrence> carrier = new ArrayList<>();
        List<Occurrence> group = new ArrayList<>();
        for (int p : positions) {
            // A parent may be extended by p when p - last - 1 lies in the gap
            // window, so last lies in [p-1-gapMax, p-1-gapMin]. Parents are
            // ordered by end, so that is a contiguous slice. Long arithmetic
            // because gapMax may be effectively unbounded.
            long low = (long) p - 1 - constraints.gapMax();
            long high = (long) p - 1 - constraints.gapMin();
            if (high < 0) {
                continue;
            }
            int from = lowerBound(parentEnds, low);
            int to = upperBound(parentEnds, high);

            group.clear();
            for (int index = from; index < to; index++) {
                Occurrence parent = parentCarrier.get(index);
                if (p - parent.start() + 1 > constraints.spanMax()) {
                    continue;
                }
                double utility = parent.utility() + externalUtility * sequence.quantityAt(p);
                if (useParentLinkOccurrences) {
                    group.add(new Occurrence(parent, p, utility));
                } else {
                    int[] extended =
                            Arrays.copyOf(parent.positions(), parent.positions().length + 1);
                    extended[extended.length - 1] = p;
                    group.add(new Occurrence(extended, utility));
                }
            }
            // Ties on the end position are ordered lexicographically on the whole
            // position tuple, which is what the enumerator's left-to-right DFS
            // produces. Ordering by start alone is not enough: a pattern that
            // repeats an item yields several tuples sharing both end and start,
            // and those came out in parent order rather than in DFS order. That
            // is not a cosmetic difference — earliest-finish greedy breaks ties
            // by list position, so the two arms could select differently and the
            // join flag would stop being result-preserving.
            group.sort(LEXICOGRAPHIC);
            carrier.addAll(group);
        }
        counters.addOccurrencesEnumerated(carrier.size());
        return carrier;
    }

    /**
     * Items that could extend this carrier at all: those sitting at a position
     * some parent tuple can legally reach.
     *
     * <p>Without this the search generates one child per alphabet symbol at every
     * node, and on a database with sixteen thousand distinct items almost all of
     * them are stillborn — the child carrier comes out empty and the subtree is
     * discarded immediately. Deriving the candidates from the carrier instead
     * produces exactly the children that are not empty, so the result is
     * unchanged and the branching factor drops from the alphabet size to what the
     * data supports.
     *
     * <p>Scanning the reachable window costs what the join itself costs, so this
     * replaces wasted work rather than adding any.
     */
    public void collectReachableItems(List<Occurrence> parentCarrier, QSequence sequence,
                                      java.util.Set<Integer> sink) {
        for (Occurrence parent : parentCarrier) {
            long low = (long) parent.end() + 1 + constraints.gapMin();
            long high = Math.min((long) parent.end() + 1 + constraints.gapMax(),
                    (long) parent.start() + constraints.spanMax() - 1);
            high = Math.min(high, sequence.length() - 1L);
            for (long p = low; p <= high; p++) {
                sink.add(sequence.itemAt((int) p));
            }
        }
    }

    /**
     * Occurrences of the pattern: the carrier entries that also satisfy the span
     * lower bound. Returns the carrier itself when the bound cannot bind, so the
     * common case allocates nothing.
     */
    public List<Occurrence> applyMinSpan(List<Occurrence> carrier, int patternLength) {
        if (constraints.spanMin() <= patternLength) {
            // Any tuple of this length already spans at least patternLength
            // positions, so the lower bound is satisfied by construction.
            return carrier;
        }
        List<Occurrence> occurrences = new ArrayList<>();
        for (Occurrence o : carrier) {
            if (o.span() >= constraints.spanMin()) {
                occurrences.add(o);
            }
        }
        return occurrences;
    }

    private int[] positionsOf(int item, QSequence sequence) {
        return usePositionDictionary
                ? dictionary.positions(item, sequence.sequenceId())
                : PositionDictionary.rescan(sequence, item);
    }

    private static int upperBound(int[] sorted, long key) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] <= key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static int lowerBound(int[] sorted, long key) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] < key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
