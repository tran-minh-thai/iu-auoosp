// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Upper bound on how many pairwise position-disjoint occurrences any extension
 * of a pattern can have inside one sequence.
 *
 * <p>Two lemmas, both proved in two lines, both monotone under pattern
 * extension. Lemma A: two disjoint occurrences cannot share a j-th coordinate,
 * so the count is at most the number of distinct j-th coordinates in the
 * prefix-closed carrier. Lemma B: each occurrence consumes r_x distinct
 * positions carrying item x, so the count times r_x is at most the number of
 * such positions, and r_x only grows under extension.
 *
 * <p>Extracted into its own class because two consumers need it: the
 * average-utility upper bound of {@link NoAuubBound1}, and the incremental
 * prefix bound of {@link PrefixWeightBound}. Computing it in two places would be
 * two places for the safety argument to drift.
 *
 * <p>Input must be the prefix-closed carrier, never the minSpan-filtered
 * occurrence list. See {@link UpperBound} for why.
 *
 * <p>Item counts are held sparsely, keyed by the (item, sequence) pair that
 * actually occurs. A dense array per item costs one slot for every sequence in
 * the database, which is invisible on a four-letter alphabet and fatal on a real
 * one — sixteen thousand items over two hundred thousand sequences is nearly
 * four billion slots. The same mistake was made three times in this codebase
 * before the shape of real data exposed it.
 */
public final class CardinalityBound {

    public enum Refinement {
        /** Number of carrier tuples. */
        ENUMERATED_COUNT,
        /** Lemma A over every coordinate. */
        COORDINATE_DISTINCT,
        /**
         * Lemma A over the first and last coordinate only.
         *
         * <p>Any single coordinate gives a valid bound, so restricting to two of
         * them is still <b>sound</b> — the top-k set cannot change, only the amount
         * of pruning. The point is that those two coordinates are {@code start()}
         * and {@code end()}, which are available without touching the position
         * tuple at all; every other coordinate needs it. For m = 2 the two sets of
         * coordinates coincide and the bound is identical.
         *
         * <p>Unlike every other flag measured in this project this one is a genuine
         * <b>trade</b>, not a free win: a weaker bound prunes less and the search
         * visits more nodes. It is here to be measured, not assumed.
         */
        COORDINATE_DISTINCT_ENDPOINTS
    }

    /**
     * The default refinement set, listed explicitly rather than {@code allOf}.
     * With {@code allOf} every refinement added later joins the default silently,
     * which is how {@code COORDINATE_DISTINCT_ENDPOINTS} — a deliberate weakening
     * — would have switched itself on the moment it was declared.
     */
    public static final Set<Refinement> ALL =
            EnumSet.of(Refinement.ENUMERATED_COUNT, Refinement.COORDINATE_DISTINCT);

    /** Lemma A from the endpoints only; sound but weaker, and it never reads a tuple. */
    public static final Set<Refinement> ENDPOINTS_ONLY =
            EnumSet.of(Refinement.ENUMERATED_COUNT, Refinement.COORDINATE_DISTINCT_ENDPOINTS);

    private final LongIntTable countByItemAndSequence;
    private final Map<Long, Integer> boxedCountsForAblation = new HashMap<>();
    /**
     * Measurement scaffolding, not a tuning knob. Both implementations of Lemma A
     * and both count tables are kept so the ablation can A/B them inside one JVM;
     * cross-JVM before/after comparisons were shown to carry 22% variance, which is
     * larger than any of the effects being claimed.
     */
    public boolean useBitsetLemmaA = true;
    public boolean usePrimitiveCountTable = true;

    public CardinalityBound(QDatabase db) {
        int positions = 0;
        for (QSequence s : db.sequences()) {
            positions += s.length();
        }
        countByItemAndSequence = new LongIntTable(positions);
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                countByItemAndSequence.increment(key(s.itemAt(p), s.sequenceId()));
                boxedCountsForAblation.merge(key(s.itemAt(p), s.sequenceId()), 1, Integer::sum);
            }
        }
    }

    /**
     * Open-addressed {@code long -> int} table for the per-(item, sequence) counts.
     *
     * <h2>Why not a HashMap</h2>
     * an earlier scenario removed the hash sets from Lemma A and the bound phase fell from 13.2%
     * to 1.5% on {@code DNA2} — but stayed at 15.5% on {@code OnlineRetail}, where
     * carriers are sparse and Lemma A was never the cost. What remained is this
     * lookup, made once per (pattern item, sequence) inside the repetitions loop:
     * a {@code HashMap<Long, Integer>} boxes the key on every probe and unboxes the
     * value on every hit, and on a database with forty thousand items that is
     * millions of short-lived objects per run.
     *
     * <p>Keys are {@code (item << 32) | sequenceId} and therefore non-negative for
     * any item and sequence identifier this project produces, so {@code Long.MIN_VALUE}
     * is available as the empty marker and no parallel occupancy array is needed.
     * The constructor rejects a negative key rather than letting it collide with
     * the marker, because a count silently read as zero would make the bound too
     * small and prune correct patterns away.
     */
    private static final class LongIntTable {

        private static final long EMPTY = Long.MIN_VALUE;

        private final long[] keys;
        private final int[] values;
        private final int mask;

        LongIntTable(int expectedEntries) {
            int capacity = Integer.highestOneBit(Math.max(16, expectedEntries * 2 - 1)) * 2;
            keys = new long[capacity];
            values = new int[capacity];
            mask = capacity - 1;
            java.util.Arrays.fill(keys, EMPTY);
        }

        private int slotOf(long key) {
            // Multiplicative mix; the low bits of (item << 32 | sequenceId) alone
            // are the sequence id, which would put every item of one sequence on
            // the same probe chain.
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> 40) & mask;
            while (keys[slot] != EMPTY && keys[slot] != key) {
                slot = (slot + 1) & mask;
            }
            return slot;
        }

        void increment(long key) {
            if (key < 0) {
                throw new IllegalArgumentException(
                        "key " + key + " is negative and would collide with the empty marker");
            }
            int slot = slotOf(key);
            keys[slot] = key;
            values[slot]++;
        }

        int getOrZero(long key) {
            int slot = slotOf(key);
            return keys[slot] == EMPTY ? 0 : values[slot];
        }
    }

    private static long key(int item, int sequenceId) {
        return ((long) item << 32) | (sequenceId & 0xffffffffL);
    }

    /**
     * Distinct items of the pattern and how often each repeats, as flat arrays.
     *
     * <p>Was a {@code Map<Integer, Integer>}. The map is built once per candidate
     * but iterated once per <em>sequence</em> of the carrier, and every iteration
     * unboxed two Integers and walked entry objects. A pattern has at most
     * {@code maxPatternLength} distinct items, so a linear scan of two int arrays
     * is both smaller and faster, and it allocates nothing per sequence.
     */
    public record Repetitions(int[] items, int[] counts) {
    }

    public static Repetitions repetitionsOf(Pattern pattern) {
        int[] items = new int[pattern.length()];
        int[] counts = new int[pattern.length()];
        int distinct = 0;
        for (int j = 0; j < pattern.length(); j++) {
            int item = pattern.itemAt(j);
            int at = -1;
            for (int d = 0; d < distinct; d++) {
                if (items[d] == item) {
                    at = d;
                    break;
                }
            }
            if (at < 0) {
                items[distinct] = item;
                counts[distinct] = 1;
                distinct++;
            } else {
                counts[at]++;
            }
        }
        return new Repetitions(java.util.Arrays.copyOf(items, distinct),
                java.util.Arrays.copyOf(counts, distinct));
    }

    /**
     * Lemma A: no set of pairwise position-disjoint occurrences can be larger than
     * the number of distinct positions appearing at any one coordinate, so the
     * minimum of those counts bounds the cardinality.
     *
     * <h2>Why a bit set and not a hash set</h2>
     * The previous version built one {@code HashSet<Integer>} per coordinate and
     * added every occurrence's position to it. That is one boxed {@code Integer},
     * one hash and one bucket probe per (occurrence, coordinate) — over roughly a
     * million occurrences per run on the real datasets, inside a phase an earlier scenario
     * measured at 13–16% of total runtime.
     *
     * <p>Positions are dense small integers bounded by the sequence, which is
     * exactly what a bit set is for: setting a bit is one shift and one OR, and
     * the cardinality is {@code Long.bitCount} over a handful of words — the real
     * sequences average 122 positions, so two words per coordinate.
     *
     * <p>The carrier is walked <b>once</b> rather than once per coordinate, so each
     * occurrence's position array is read once instead of m times. The maximum
     * position is taken from {@code end()}, which needs no tuple access and does
     * not assume the carrier is sorted — assuming that here would make the bound
     * silently wrong on any caller that passed an unsorted list, and a bound that
     * is silently too small prunes away correct answers.
     */
    /** The pre-an earlier scenario implementation, kept so the two can be compared in one JVM. */
    private static int coordinateDistinctBoundHashed(Pattern pattern, List<Occurrence> carrier,
                                                     boolean endpointsOnly) {
        int best = Integer.MAX_VALUE;
        for (int j = 0; j < pattern.length(); j++) {
            if (endpointsOnly && j != 0 && j != pattern.length() - 1) {
                continue;
            }
            Set<Integer> distinct = new HashSet<>();
            for (Occurrence o : carrier) {
                distinct.add(o.positions()[j]);
            }
            best = Math.min(best, distinct.size());
        }
        return best;
    }

    private static int coordinateDistinctBound(Pattern pattern, List<Occurrence> carrier,
                                               boolean endpointsOnly) {
        int maxPosition = 0;
        for (Occurrence o : carrier) {
            maxPosition = Math.max(maxPosition, o.end());
        }
        int m = pattern.length();
        int words = (maxPosition >> 6) + 1;
        long[] bits = new long[m * words];

        if (endpointsOnly) {
            // start() and end() only, so the position tuple is never materialised.
            for (Occurrence o : carrier) {
                int first = o.start();
                bits[first >> 6] |= 1L << (first & 63);
                int last = o.end();
                bits[(m - 1) * words + (last >> 6)] |= 1L << (last & 63);
            }
        } else {
            for (Occurrence o : carrier) {
                int[] positions = o.positions();
                int base = 0;
                for (int j = 0; j < m; j++, base += words) {
                    int p = positions[j];
                    bits[base + (p >> 6)] |= 1L << (p & 63);
                }
            }
        }

        int best = Integer.MAX_VALUE;
        for (int j = 0; j < m; j++) {
            if (endpointsOnly && j != 0 && j != m - 1) {
                continue;
            }
            int base = j * words;
            int distinct = 0;
            for (int w = 0; w < words; w++) {
                distinct += Long.bitCount(bits[base + w]);
            }
            best = Math.min(best, distinct);
        }
        return best;
    }

    public int forSequence(Pattern pattern,
                           int sequenceId,
                           List<Occurrence> carrier,
                           Repetitions repetitions,
                           Set<Refinement> refinements) {
        int best = Integer.MAX_VALUE;

        int[] items = repetitions.items();
        int[] counts = repetitions.counts();
        for (int d = 0; d < items.length; d++) {
            long k = key(items[d], sequenceId);
            int available = usePrimitiveCountTable
                    ? countByItemAndSequence.getOrZero(k)
                    : boxedCountsForAblation.getOrDefault(k, 0);
            best = Math.min(best, available / counts[d]);
        }

        if (refinements.contains(Refinement.ENUMERATED_COUNT)) {
            best = Math.min(best, carrier.size());
        }
        boolean allCoordinates = refinements.contains(Refinement.COORDINATE_DISTINCT);
        boolean endpointsOnly = refinements.contains(Refinement.COORDINATE_DISTINCT_ENDPOINTS);
        if ((allCoordinates || endpointsOnly) && !carrier.isEmpty()) {
            best = Math.min(best, useBitsetLemmaA
                    ? coordinateDistinctBound(pattern, carrier, !allCoordinates)
                    : coordinateDistinctBoundHashed(pattern, carrier, !allCoordinates));
        }
        return best;
    }
}
