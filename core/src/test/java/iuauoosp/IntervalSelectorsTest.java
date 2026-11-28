// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.IntervalEarliestFinishSelector;
import iuauoosp.select.IntervalLeftmostNoRetrySelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The two readings of BHAN-Miner's occurrence selection: the set its definition of the
 * non-overlapping occurrence set describes, and the set its published support procedure
 * computes.
 *
 * <p>Each case is chosen so that a plausible mistake changes its answer: testing
 * shared positions instead of interval intersection, restarting at the end instead
 * of one past it, retrying a placement in the published procedure, or breaking a
 * tie other than by the coordinate-wise smallest occurrence.
 */
class IntervalSelectorsTest {

    private record Case(QSequence sequence, Pattern pattern, List<Occurrence> occurrences) {
    }

    private static Case make(int[] items, double[] quantities, int[] pattern, Constraints c, int alphabet) {
        QSequence sequence = new QSequence(0, items, quantities);
        Map<Integer, Double> profits = new HashMap<>();
        for (int item = 1; item <= alphabet; item++) {
            profits.put(item, 1.0);
        }
        QDatabase db = new QDatabase("t", List.of(sequence), profits);
        OccurrenceEnumerator enumerator = new OccurrenceEnumerator(
                PositionDictionary.build(db), c, true, new Counters());
        return new Case(sequence, new Pattern(pattern),
                new ArrayList<>(enumerator.enumerate(new Pattern(pattern), sequence)));
    }

    private static double[] ones(int n) {
        double[] q = new double[n];
        java.util.Arrays.fill(q, 1.0);
        return q;
    }

    private static List<int[]> chosen(Case k, SelectionResult r) {
        List<int[]> out = new ArrayList<>();
        for (int index : r.selectedIndices()) {
            out.add(k.occurrences().get(index).positions());
        }
        return out;
    }

    private static SelectionResult leftmost(Case k, Constraints c) {
        return new IntervalLeftmostNoRetrySelector(c).select(k.sequence(), k.pattern(), new int[0],
                k.occurrences(), false);
    }

    @Test
    void thePublishedProcedureStopsWhereTheDefinitionContinues() {
        // Pattern (a, b), gap [0, 0], sequence a a b: the first a has no b next to it.
        Constraints c = new Constraints(0, 0, 1, 10);
        Case k = make(new int[] {1, 1, 2}, ones(3), new int[] {1, 2}, c, 2);
        assertEquals(1, k.occurrences().size());
        SelectionResult definition = new IntervalEarliestFinishSelector().select(k.occurrences(), false);
        assertEquals(1, definition.selectedCount());
        assertArrayEquals(new int[] {1, 2}, chosen(k, definition).get(0));
        assertEquals(0, leftmost(k, c).selectedCount());
    }

    @Test
    void intervalsMustBeDisjointNotOnlyPositions() {
        // (a, b) with gap [0, 3] on a a b b: (0, 2) and (1, 3) share no position but
        // their intervals intersect, so only one of them may be taken.
        Constraints c = new Constraints(0, 3, 1, 10);
        Case k = make(new int[] {1, 1, 2, 2}, ones(4), new int[] {1, 2}, c, 2);
        SelectionResult r = new IntervalEarliestFinishSelector().select(k.occurrences(), false);
        assertEquals(1, r.selectedCount());
        assertEquals(1, leftmost(k, c).selectedCount());
    }

    @Test
    void theNextSearchStartsOnePastTheEnd() {
        // (a, b) with gap [0, 0] on a b a b: (0, 1) then (2, 3).
        Constraints c = new Constraints(0, 0, 1, 10);
        Case k = make(new int[] {1, 2, 1, 2}, ones(4), new int[] {1, 2}, c, 2);
        SelectionResult r = new IntervalEarliestFinishSelector().select(k.occurrences(), false);
        assertEquals(2, r.selectedCount());
        assertEquals(2, leftmost(k, c).selectedCount());
        // Pattern (a, a) on a a a: (0, 1), and then nothing, because (1, 2) starts at the
        // end of (0, 1). Restarting AT the end instead of one past it would also take (1, 2).
        Case aa = make(new int[] {1, 1, 1}, ones(3), new int[] {1, 1}, c, 1);
        assertEquals(1, new IntervalEarliestFinishSelector().select(aa.occurrences(), false).selectedCount());
        assertEquals(1, leftmost(aa, c).selectedCount());
    }

    @Test
    void aTieOnTheEndIsBrokenByTheSmallestOccurrence() {
        // (a, b) with gap [0, 3] on a a b: (0, 2) and (1, 2) both end at 2. Quantities
        // make them differ, so the choice shows in the value.
        Constraints c = new Constraints(0, 3, 1, 10);
        Case k = make(new int[] {1, 1, 2}, new double[] {1, 9, 1}, new int[] {1, 2}, c, 2);
        SelectionResult r = new IntervalEarliestFinishSelector().select(k.occurrences(), false);
        assertArrayEquals(new int[] {0, 2}, chosen(k, r).get(0));
        assertEquals(2.0, r.totalUtility(), 1e-9);
        assertArrayEquals(new int[] {0, 2}, chosen(k, leftmost(k, c)).get(0));
    }

    @Test
    void spanAdmissionBoundsTheWindowWithoutRetrying() {
        // (a, b, c) with gap [0, 2] and span at most 4 on a b _ _ c ... the leftmost
        // placement a=0, b=1 leaves c at 4 outside span 4 (0..3), so nothing is found.
        Constraints c = new Constraints(0, 2, 1, 4);
        Case k = make(new int[] {1, 2, 4, 4, 3}, ones(5), new int[] {1, 2, 3}, c, 4);
        assertEquals(0, k.occurrences().size());
        assertEquals(0, leftmost(k, c).selectedCount());
    }

    @Test
    void randomInstancesAgreeWithTheirDefinitions() {
        Random rng = new Random(20260927L);
        int compared = 0;
        int leftmostShort = 0;
        int belowExact = 0;
        for (int t = 0; t < 3000; t++) {
            int alphabet = 2 + rng.nextInt(2);
            int n = 3 + rng.nextInt(10);
            int[] items = new int[n];
            double[] q = new double[n];
            for (int i = 0; i < n; i++) {
                items[i] = 1 + rng.nextInt(alphabet);
                q[i] = 1 + rng.nextInt(9);
            }
            int m = 2 + rng.nextInt(2);
            int[] pattern = new int[m];
            for (int i = 0; i < m; i++) {
                pattern[i] = 1 + rng.nextInt(alphabet);
            }
            int gapMax = rng.nextInt(3);
            Constraints c = new Constraints(0, gapMax, 1, 2 + rng.nextInt(8));
            Case k = make(items, q, pattern, c, alphabet);
            if (k.occurrences().isEmpty()) {
                continue;
            }
            SelectionResult def = new IntervalEarliestFinishSelector().select(k.occurrences(), false);
            SelectionResult alg = leftmost(k, c);
            double exact = new WmnosWindowDP(c).select(k.occurrences(), false).totalUtility();

            // Both sets are pairwise interval-disjoint.
            for (SelectionResult r : List.of(def, alg)) {
                List<int[]> s = chosen(k, r);
                for (int i = 0; i < s.size(); i++) {
                    for (int j = i + 1; j < s.size(); j++) {
                        int[] a = s.get(i);
                        int[] b = s.get(j);
                        assertTrue(a[a.length - 1] < b[0] || b[b.length - 1] < a[0],
                                "intervals intersect: " + java.util.Arrays.toString(a) + " "
                                        + java.util.Arrays.toString(b));
                    }
                }
                assertTrue(r.totalUtility() <= exact + 1e-9, "above the exact optimum");
            }
            // The definition reaches the largest number of interval-disjoint occurrences.
            assertEquals(maxDisjoint(k.occurrences()), def.selectedCount(),
                    "definition is not maximum-cardinality on " + java.util.Arrays.toString(items));
            // The procedure never finds more than the definition.
            assertTrue(alg.selectedCount() <= def.selectedCount());
            if (alg.selectedCount() < def.selectedCount()) {
                leftmostShort++;
            }
            if (def.totalUtility() < exact - 1e-9) {
                belowExact++;
            }
            compared++;
        }
        // Denominators: the cases where the two readings and the optimum differ must occur.
        assertTrue(compared >= 1500, "only " + compared + " instances had an occurrence");
        assertTrue(leftmostShort > 0, "no instance separated the procedure from the definition");
        assertTrue(belowExact > 0, "no instance separated the definition from the exact optimum");
    }

    /** Largest pairwise interval-disjoint subset, by exhaustive search. */
    private static int maxDisjoint(List<Occurrence> occurrences) {
        return best(occurrences, 0, Integer.MIN_VALUE);
    }

    private static int best(List<Occurrence> occ, int from, int boundary) {
        int result = 0;
        for (int i = from; i < occ.size(); i++) {
            if (occ.get(i).start() > boundary) {
                result = Math.max(result, 1 + best(occ, i + 1, occ.get(i).end()));
            }
        }
        return result;
    }
}
