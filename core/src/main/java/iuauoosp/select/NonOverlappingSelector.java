// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Maximum-weight selection under the <b>non-overlapping</b> condition, that is,
 * under the compatibility relation of the NOSEP line: two occurrences conflict
 * only when they use the same position <em>at the same pattern index</em>.
 *
 * <p>This is not the relation the rest of this project uses. Everything else
 * enforces the one-off condition, where sharing a position at any pair of
 * indices is a conflict. The class exists to answer one question with a
 * measurement instead of an argument: what does adopting the one-off condition
 * change in the result, as opposed to merely in the definition. It is a
 * comparison arm and must never become the default.
 *
 * <h2>Exactness, and where it stops</h2>
 *
 * <p><b>Correction, 2026-08-15.</b> This paragraph previously read: "the
 * constraint is an intersection of as many partition matroids as the pattern is
 * long, so for length at least three there is no reason to expect a polynomial
 * optimum". The first half is true and the conclusion drawn from it was
 * <em>false</em> for the regime that matters. Under a bounded span the same
 * sliding-window construction that {@link WmnosWindowDP} uses for one-off is
 * exact here too: two occurrences can only conflict if they share a position,
 * each spans at most W, so their starts lie within W of each other, and
 * carrying — for every position still inside the trailing window — the set of
 * pattern indices already consumed there separates past from future. That is
 * the one-off state with a subset of indices in place of a single bit,
 * so the cost is O(2^(mb)) per step with b &lt;= W tracked positions:
 * polynomial in the sequence length for fixed span and pattern length, and
 * fixed-parameter tractable in both. A reference implementation was checked
 * against the exhaustive oracle on 1319 random instances with 0 mismatches,
 * including 1072 with a positive gap bound and 811 whose pattern repeats an
 * item; injecting the wrong conflict test produced 563 mismatches, so the check
 * can reject. Whether the problem is hard once the span is <em>unbounded</em>
 * is open, exactly as it is for one-off — a general three-matroid-intersection
 * hardness result says nothing about this restricted family, and no reduction
 * has been given.
 *
 * <p>The window solver is therefore worth implementing and is not implemented
 * here yet. Until it is, this class is exact in two regimes and refuses
 * everywhere else, loudly, rather than returning a heuristic value that would
 * be read as an optimum. The refusal now names a missing implementation rather
 * than a missing algorithm:
 *
 * <ul>
 *   <li><b>Contiguous occurrences</b> ({@code gapMax == 0}). An occurrence is
 *       then determined by its start position, and two occurrences with
 *       different starts differ at every index, so every pair is compatible and
 *       the optimum is the whole set. This is checked at run time by verifying
 *       that the starts are distinct, not assumed from the argument above.</li>
 *   <li><b>Small instances</b>, where every subset is enumerated.</li>
 * </ul>
 *
 * <p>The first regime is the one the comparison runs in, and it is also the
 * regime in which the condition departs from one-off the most: taking the whole
 * occurrence set is precisely the multiple charging of a single position that
 * the soundness theorem rules out.
 */
public final class NonOverlappingSelector implements OccurrenceSelector {

    /** Above this many occurrences the exhaustive branch refuses instead of hanging. */
    private final int maxOccurrencesForSearch;

    private final Constraints constraints;

    public NonOverlappingSelector(Constraints constraints) {
        this(constraints, 22);
    }

    public NonOverlappingSelector(Constraints constraints, int maxOccurrencesForSearch) {
        this.constraints = constraints;
        this.maxOccurrencesForSearch = maxOccurrencesForSearch;
    }

    @Override
    public String name() {
        return "nonoverlapping-max";
    }

    @Override
    public boolean isExact() {
        return true;
    }

    /** True when this class can return the optimum without enumerating subsets. */
    public static boolean hasLinearOptimum(Constraints constraints) {
        return constraints.gapMax() == 0;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        int n = occurrences.size();
        if (n == 0) {
            return SelectionResult.empty();
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;

        if (hasLinearOptimum(constraints) && startsAreDistinct(occurrences)) {
            double total = 0;
            List<Integer> all = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                total += occurrences.get(i).utility();
                all.add(i);
            }
            return new SelectionResult(total, n, List.copyOf(all),
                    OccurrenceSelector.maxUtility(occurrences), n, crossing, true);
        }

        if (n > maxOccurrencesForSearch) {
            throw new IllegalStateException(
                    "NonOverlappingSelector refused an instance with " + n
                            + " occurrences under gapMax=" + constraints.gapMax()
                            + " (search limit " + maxOccurrencesForSearch + "). An exact "
                            + "sliding-window solver exists for bounded span and is verified "
                            + "against the oracle, but is NOT implemented in this class yet. "
                            + "Run the comparison with gapMax=0, where the optimum is the "
                            + "whole occurrence set, or shrink the instance. Do not read a "
                            + "heuristic value from this class as an optimum.");
        }

        boolean[][] conflict = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                boolean c = sharesPositionAtSameIndex(occurrences.get(i), occurrences.get(j));
                conflict[i][j] = c;
                conflict[j][i] = c;
            }
        }
        double[] suffix = new double[n + 1];
        for (int i = n - 1; i >= 0; i--) {
            suffix[i] = suffix[i + 1] + occurrences.get(i).utility();
        }
        Best best = new Best();
        search(0, 0.0, new ArrayList<>(), occurrences, conflict, suffix, best);
        return new SelectionResult(best.value, best.indices.size(), List.copyOf(best.indices),
                OccurrenceSelector.maxUtility(occurrences), n, crossing, true);
    }

    /**
     * The non-overlapping conflict: same position at the same pattern index. The
     * one-off conflict, {@code Occurrence.sharesPositionWith}, compares every
     * pair of indices instead, and the two differ exactly when the pattern
     * repeats an item.
     */
    private static boolean sharesPositionAtSameIndex(Occurrence a, Occurrence b) {
        int[] left = a.positions();
        int[] right = b.positions();
        int common = Math.min(left.length, right.length);
        for (int q = 0; q < common; q++) {
            if (left[q] == right[q]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Verifies the premise of the linear branch rather than trusting it. With
     * contiguous occurrences the start determines the whole tuple, so distinct
     * starts mean no two occurrences agree anywhere.
     */
    private static boolean startsAreDistinct(List<Occurrence> occurrences) {
        Set<Integer> seen = new HashSet<>(occurrences.size() * 2);
        for (Occurrence o : occurrences) {
            if (!seen.add(o.start())) {
                return false;
            }
        }
        return true;
    }

    private static void search(int index, double value, List<Integer> chosen,
                               List<Occurrence> occurrences, boolean[][] conflict,
                               double[] suffix, Best best) {
        if (value + suffix[index] <= best.value) {
            return;
        }
        if (index == occurrences.size()) {
            if (value > best.value) {
                best.value = value;
                best.indices = new ArrayList<>(chosen);
            }
            return;
        }
        boolean compatible = true;
        for (int taken : chosen) {
            if (conflict[taken][index]) {
                compatible = false;
                break;
            }
        }
        if (compatible) {
            chosen.add(index);
            search(index + 1, value + occurrences.get(index).utility(),
                    chosen, occurrences, conflict, suffix, best);
            chosen.remove(chosen.size() - 1);
        }
        search(index + 1, value, chosen, occurrences, conflict, suffix, best);
    }

    private static final class Best {
        private double value = 0.0;
        private List<Integer> indices = new ArrayList<>();
    }
}
