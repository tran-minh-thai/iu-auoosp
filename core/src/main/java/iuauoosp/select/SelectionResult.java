// SPDX-License-Identifier: MIT
package iuauoosp.select;

import java.util.List;

/**
 * Outcome of one occurrence-selection call on one (pattern, sequence) pair.
 *
 * @param totalUtility        value of WMNOS(P, S_i) under the selector used
 * @param selectedCount       number of chosen occurrences. Always populated; the
 *                            occurrence-normalized variant of average utility needs it
 *                            even when the chosen set itself is not reconstructed.
 * @param selectedIndices     indices, into the enumerated list, of the chosen occurrences.
 *                            May be empty while {@code selectedCount} is positive: the
 *                            sliding-window dynamic program can report the optimal value
 *                            and cardinality without paying for back-pointers, and mining
 *                            never needs the set itself. Reconstruction is switched on for
 *                            correctness checking and for the worked-example traces.
 * @param maxOccurrenceUtility largest ou over all enumerated occurrences; feeds the
 *                             loose upper bound of Candidate 1
 * @param occurrenceCount      number of enumerated occurrences N
 * @param crossingCompatiblePairs number of pairs that are position-disjoint yet have
 *                             intersecting position intervals, i.e. interleaving pairs.
 *                             Zero means the endpoint recurrence is optimal on this
 *                             instance; a positive value means it may not be. Only
 *                             populated when the caller asks for it, because it costs O(N^2).
 * @param exact               whether the selector guarantees the optimum on this input
 */
public record SelectionResult(
        double totalUtility,
        int selectedCount,
        List<Integer> selectedIndices,
        double maxOccurrenceUtility,
        int occurrenceCount,
        long crossingCompatiblePairs,
        boolean exact) {

    public SelectionResult {
        if (!selectedIndices.isEmpty() && selectedIndices.size() != selectedCount) {
            throw new IllegalArgumentException(
                    "selectedIndices has " + selectedIndices.size()
                            + " entries but selectedCount is " + selectedCount);
        }
    }

    public static SelectionResult empty() {
        return new SelectionResult(0.0, 0, List.of(), 0.0, 0, 0L, true);
    }
}
