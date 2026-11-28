// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Exact weighted-interval-scheduling dynamic program for WMNOS.
 *
 * <p>Occurrences arrive sorted by end position. With {@code pred(j)} the last
 * occurrence whose end lies strictly before the start of occurrence j, the
 * recurrence is
 *
 * <pre>
 *   OPT(j) = max( OPT(j-1), ou(o_j) + OPT(pred(j)) )
 * </pre>
 *
 * <p><b>Scope of the optimality guarantee, established by measurement.</b> The
 * recurrence treats two occurrences as conflicting whenever their position
 * intervals intersect, while the problem only forbids sharing a position. The
 * two relations coincide exactly when every occurrence covers a contiguous
 * block, that is when {@code gapMax == 0}. In that regime the recurrence is the
 * classical weighted interval scheduling dynamic program and is optimal.
 *
 * <p>As soon as {@code gapMax >= 1} occurrences interleave, and the recurrence
 * is <em>not</em> optimal. Random sweeps against the exhaustive oracle put the
 * rate of strictly suboptimal instances at roughly a third for m = 2 and a
 * sixth for m = 3, and on some instances the recurrence returns less than plain
 * earliest-finish greedy. Smallest reproduction: sequence A A B B A A with
 * quantities (8, 8, 6, 7, 8, 9), pattern AB, gap [0,1], span [2,3]. The
 * occurrences (1,3) and (2,4) are position-disjoint but their intervals cross,
 * so the recurrence keeps only one of them and returns 15 where the optimum,
 * which greedy also finds, is 29.
 *
 * <p>The class is therefore kept as a heuristic and as a lower bound, never as
 * the exactness reference. {@link ExhaustiveSelector} is the reference. Whether
 * WMNOS admits any polynomial exact algorithm for {@code gapMax >= 1} is open.
 */
public final class WmnosDP implements OccurrenceSelector {

    @Override
    public String name() {
        return "endpoint-dp";
    }

    @Override
    public boolean isExact() {
        return false;
    }

    /**
     * The recurrence is optimal exactly when occurrences cannot interleave,
     * which the gap constraint decides. Callers that need an exact value under
     * other constraints must use the oracle or an exact solver.
     */
    public static boolean isExactUnder(iuauoosp.model.Constraints constraints) {
        return constraints.gapMax() == 0;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        int n = occurrences.size();
        if (n == 0) {
            return SelectionResult.empty();
        }

        int[] ends = new int[n];
        for (int i = 0; i < n; i++) {
            ends[i] = occurrences.get(i).end();
        }

        double[] opt = new double[n + 1];
        int[] pred = new int[n];
        for (int j = 0; j < n; j++) {
            pred[j] = lastEndingBefore(ends, j, occurrences.get(j).start());
            double take = occurrences.get(j).utility() + opt[pred[j] + 1];
            double skip = opt[j];
            opt[j + 1] = Math.max(skip, take);
        }

        List<Integer> selected = new ArrayList<>();
        int j = n;
        while (j > 0) {
            int idx = j - 1;
            double take = occurrences.get(idx).utility() + opt[pred[idx] + 1];
            if (take >= opt[j - 1] && Double.compare(opt[j], take) == 0) {
                selected.add(idx);
                j = pred[idx] + 1;
            } else {
                j = j - 1;
            }
        }
        Collections.reverse(selected);

        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;

        return new SelectionResult(
                opt[n],
                selected.size(),
                List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences),
                n,
                crossing,
                false);
    }

    /**
     * Index of the last occurrence, among 0..j-1, whose end is strictly before
     * {@code start}. Returns -1 when none exists. Binary search over the ends
     * array is what makes the whole selection O(N log N).
     */
    private static int lastEndingBefore(int[] ends, int j, int start) {
        int lo = 0;
        int hi = j - 1;
        int answer = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (ends[mid] < start) {
                answer = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return answer;
    }
}
