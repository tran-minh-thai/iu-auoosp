// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Exact weighted interval scheduling over the occurrences of one pattern in one
 * sequence: the maximum-utility set of occurrences whose position intervals
 * {@code [start, end]} are pairwise disjoint.
 *
 * <p>This is the optimum of the interval-disjoint conflict relation used by the
 * BHAN-Miner line, with the occurrence utilities of this project as weights. Two
 * interval-disjoint occurrences share no position, so every feasible set is also
 * feasible under the one-off condition; hence the value never exceeds the optimum of
 * {@link WmnosWindowDP}, and it never falls below the greedy earliest-finish set of
 * {@link IntervalEarliestFinishSelector}, which is one feasible set of the same
 * relation. The gap to the first is the cost of the interval-disjoint condition, the
 * gap to the second is what greedy selection loses.
 *
 * <p>The occurrence list arrives sorted by end position. The classical recurrence is
 * used: with {@code p(i)} the last occurrence ending before occurrence {@code i}
 * starts, {@code best[i] = max(best[i-1], w_i + best[p(i)])}; {@code p} is found by
 * binary search over the end positions, so a call costs {@code O(n log n)}.
 */
public final class IntervalWeightedExactSelector implements OccurrenceSelector {

    @Override
    public String name() {
        return "interval-exact-weighted";
    }

    @Override
    public boolean isExact() {
        // Exact for the interval-disjoint relation, not for the one-off condition.
        return false;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        int n = occurrences.size();
        int[] ends = new int[n];
        for (int i = 0; i < n; i++) {
            ends[i] = occurrences.get(i).end();
            if (i > 0 && ends[i] < ends[i - 1]) {
                throw new IllegalArgumentException("occurrences must be sorted by end position");
            }
        }
        // best[i] is the optimum over the first i occurrences; predecessor[i] is the
        // number of leading occurrences compatible with occurrence i-1.
        double[] best = new double[n + 1];
        int[] predecessor = new int[n + 1];
        boolean[] taken = new boolean[n + 1];
        for (int i = 1; i <= n; i++) {
            Occurrence o = occurrences.get(i - 1);
            int p = countEndingBefore(ends, o.start());
            predecessor[i] = p;
            double with = o.utility() + best[p];
            if (with > best[i - 1]) {
                best[i] = with;
                taken[i] = true;
            } else {
                best[i] = best[i - 1];
            }
        }
        List<Integer> selected = new ArrayList<>();
        for (int i = n; i > 0; ) {
            if (taken[i]) {
                selected.add(i - 1);
                i = predecessor[i];
            } else {
                i--;
            }
        }
        Collections.reverse(selected);
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(best[n], selected.size(), List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences), n, crossing, false);
    }

    /** Number of leading entries of the sorted array that are smaller than {@code start}. */
    private static int countEndingBefore(int[] ends, int start) {
        int lo = 0;
        int hi = ends.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ends[mid] < start) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
