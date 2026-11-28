// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.List;

/**
 * Strategy for the Weighted Maximum Non-Overlapping Occurrence Selection
 * problem. Every implementation receives the same enumerated occurrence list,
 * sorted by end position.
 *
 * <p>Swapping implementations changes the produced top-k set, so a swap is a
 * method comparison and belongs to {@code tab_method_comparison}, never to
 * {@code tab_ablation}.
 */
public interface OccurrenceSelector {

    String name();

    /** True when the selector is guaranteed to return the optimum on any input. */
    boolean isExact();

    SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs);

    /**
     * Shared helper: number of pairs that are compatible in the true problem
     * yet forbidden by any endpoint-interval reasoning. Reported by an earlier scenario and by
     * the correctness scenario.
     */
    static long countCrossingCompatiblePairs(List<Occurrence> occurrences) {
        long count = 0;
        for (int i = 0; i < occurrences.size(); i++) {
            for (int j = i + 1; j < occurrences.size(); j++) {
                if (occurrences.get(i).isCrossingCompatibleWith(occurrences.get(j))) {
                    count++;
                }
            }
        }
        return count;
    }

    static double maxUtility(List<Occurrence> occurrences) {
        double max = 0;
        for (Occurrence o : occurrences) {
            max = Math.max(max, o.utility());
        }
        return max;
    }
}
