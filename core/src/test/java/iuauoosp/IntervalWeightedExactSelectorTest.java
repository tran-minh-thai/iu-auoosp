// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.model.Occurrence;
import iuauoosp.select.IntervalEarliestFinishSelector;
import iuauoosp.select.IntervalWeightedExactSelector;
import iuauoosp.select.SelectionResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The exact interval selector against subset enumeration, and against greedy earliest finish. */
class IntervalWeightedExactSelectorTest {

    private static double bruteForce(List<Occurrence> occ) {
        int n = occ.size();
        double best = 0;
        for (int mask = 0; mask < (1 << n); mask++) {
            List<Occurrence> chosen = new ArrayList<>();
            double total = 0;
            for (int i = 0; i < n; i++) {
                if ((mask >> i & 1) != 0) {
                    chosen.add(occ.get(i));
                    total += occ.get(i).utility();
                }
            }
            chosen.sort(Comparator.comparingInt(Occurrence::start));
            boolean ok = true;
            for (int i = 1; i < chosen.size() && ok; i++) {
                ok = chosen.get(i - 1).end() < chosen.get(i).start();
            }
            if (ok) {
                best = Math.max(best, total);
            }
        }
        return best;
    }

    @Test
    void matchesSubsetEnumerationAndDominatesGreedy() {
        Random random = new Random(20261209);
        int compared = 0;
        int greedyStrictlyBelow = 0;
        for (int trial = 0; trial < 3000; trial++) {
            int n = 1 + random.nextInt(11);
            List<Occurrence> occ = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int a = random.nextInt(14);
                int b = a + 1 + random.nextInt(5);
                int[] positions = random.nextBoolean() ? new int[] {a, b}
                        : new int[] {a, (a + b) / 2 == a ? a + 1 : (a + b) / 2, Math.max(b, a + 2)};
                occ.add(new Occurrence(positions, 1 + random.nextInt(9)));
            }
            occ.sort(Comparator.comparingInt(Occurrence::end)
                    .thenComparing((x, y) -> x.compareLexicographically(y)));
            SelectionResult exact = new IntervalWeightedExactSelector().select(occ, false);
            SelectionResult greedy = new IntervalEarliestFinishSelector().select(occ, false);
            assertEquals(bruteForce(occ), exact.totalUtility(), 1e-9, "trial " + trial);
            assertTrue(greedy.totalUtility() <= exact.totalUtility() + 1e-9, "trial " + trial);
            // The returned indices must be a feasible set with the reported value.
            double sum = 0;
            int lastEnd = Integer.MIN_VALUE;
            for (int idx : exact.selectedIndices()) {
                assertTrue(occ.get(idx).start() > lastEnd, "selected set overlaps, trial " + trial);
                lastEnd = occ.get(idx).end();
                sum += occ.get(idx).utility();
            }
            assertEquals(exact.totalUtility(), sum, 1e-9);
            compared++;
            if (greedy.totalUtility() < exact.totalUtility() - 1e-9) {
                greedyStrictlyBelow++;
            }
        }
        assertEquals(3000, compared);
        // The test must be able to see a difference, or it would pass against a copy of greedy.
        assertTrue(greedyStrictlyBelow > 100, "greedy below exact in only " + greedyStrictlyBelow);
    }
}
