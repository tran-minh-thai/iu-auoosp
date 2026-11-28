// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.List;

/**
 * Earliest-finish selection of pairwise interval-disjoint occurrences, as the
 * occurrence set of BHAN-Miner (Tang et al., Expert Systems With Applications 334,
 * 2027, 133884) is defined.
 *
 * <p>Their conflict relation is interval disjointness: two occurrences
 * are non-overlapping "if their spans are disjoint, i.e., [t1, tl] ∩ [t'1, t'l] = ∅".
 * Their occurrence set is built "using the greedy earliest-finish strategy: at
 * each step with leftmost available position pos, FindFirstMatch returns a valid
 * occurrence whose end position is minimal among all valid occurrences with start
 * position ≥ pos", and the next step starts at the end position plus one. Their
 * utility sums the occurrence utilities over that set.
 *
 * <p>This class applies that definition to the occurrences this miner enumerates,
 * so gap and span admission are this project's. The definition does not say which
 * occurrence to take when several share the minimal end; their lemma on FindFirstMatch
 * states that
 * the occurrence returned is coordinate-wise minimal, and the lexicographically
 * smallest occurrence among those ending first is that occurrence whenever it
 * exists, so that is the one taken.
 *
 * <p>The support procedure they publish in pseudo-code does not always compute this set;
 * {@link IntervalLeftmostNoRetrySelector} is that procedure. Interval-disjoint
 * occurrences share no position, so the set is feasible under one-off and its value
 * never exceeds the exact optimum.
 */
public final class IntervalEarliestFinishSelector implements OccurrenceSelector {

    @Override
    public String name() {
        return "interval-earliest-finish";
    }

    @Override
    public boolean isExact() {
        return false;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        List<Integer> selected = new ArrayList<>();
        double total = 0;
        int leftBoundary = Integer.MIN_VALUE;
        int i = 0;
        while (i < occurrences.size()) {
            int end = occurrences.get(i).end();
            int best = -1;
            int j = i;
            for (; j < occurrences.size() && occurrences.get(j).end() == end; j++) {
                Occurrence candidate = occurrences.get(j);
                if (candidate.start() >= leftBoundary
                        && (best < 0 || candidate.compareLexicographically(occurrences.get(best)) < 0)) {
                    best = j;
                }
            }
            if (best >= 0) {
                selected.add(best);
                total += occurrences.get(best).utility();
                leftBoundary = end + 1;
            }
            i = j;
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(total, selected.size(), List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences), occurrences.size(), crossing, false);
    }
}
