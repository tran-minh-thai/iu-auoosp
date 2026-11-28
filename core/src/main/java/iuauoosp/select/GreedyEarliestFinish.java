// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.List;

/**
 * Earliest-finish greedy selection: scan occurrences in ascending end position
 * and take one whenever it shares no position with anything already taken.
 *
 * <p>This is the rule that counting-based non-overlapping miners use
 * implicitly, and it is optimal when every occurrence of a pattern carries the
 * same utility. With position-dependent internal utility it is not, and the
 * size of that error is the quantity {@code delta_greedy} reported by an earlier scenario and
 * an earlier scenario.
 *
 * <p>Conflict is tested on shared positions, not on interval intersection, so
 * that the comparison against the dynamic program isolates the selection rule
 * and not the conflict model.
 */
public final class GreedyEarliestFinish implements OccurrenceSelector {

    @Override
    public String name() {
        return "greedy-earliest-finish";
    }

    @Override
    public boolean isExact() {
        return false;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        List<Integer> selected = new ArrayList<>();
        List<Occurrence> taken = new ArrayList<>();
        double total = 0;
        for (int i = 0; i < occurrences.size(); i++) {
            Occurrence candidate = occurrences.get(i);
            boolean conflicts = false;
            for (Occurrence t : taken) {
                if (candidate.sharesPositionWith(t)) {
                    conflicts = true;
                    break;
                }
            }
            if (!conflicts) {
                selected.add(i);
                taken.add(candidate);
                total += candidate.utility();
            }
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(
                total,
                selected.size(),
                List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences),
                occurrences.size(),
                crossing,
                false);
    }

    /**
     * Cardinality of the greedy solution, i.e. the non-overlapping support used
     * by the counting-based line. Needed by Candidate 1 of the upper bound.
     */
    public int nonOverlappingSupport(List<Occurrence> occurrences) {
        return select(occurrences, false).selectedCount();
    }
}
