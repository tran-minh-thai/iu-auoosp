// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The support routine BHAN-Miner publishes in pseudo-code (Tang et al., Expert
 * Systems With Applications 334, 2027, 133884, Calc-support and FindFirstMatch),
 * on single-item positions.
 *
 * <p>From a left boundary {@code pos}, FindFirstMatch places each pattern item at the
 * first position in its window: the first item anywhere at or after {@code pos},
 * each later item in {@code [prev + 1 + gapMin, prev + 1 + gapMax]}. If a window
 * holds no match it returns "not found" without trying another placement, and
 * Calc-support then stops scanning the sequence; after a match it restarts at the
 * end position plus one.
 *
 * <p>Their definition of the occurrence set, and their lemma on FindFirstMatch, state
 * that this returns the earliest-finishing
 * valid occurrence at or after {@code pos}. With a gap upper bound it need not: for
 * pattern (a, b) with gap [0, 0] on the sequence a a b, the first a leaves no b in
 * its window, so nothing is found although (1, 2) is valid.
 * {@link IntervalEarliestFinishSelector} is the definition; this class is the
 * procedure.
 *
 * <p>Span admission is this project's addition, the same way it was added to the
 * HAOP-Miner traversal: the window of each later item also ends at
 * {@code first + spanMax - 1}, and an occurrence shorter than {@code spanMin} counts
 * as not found, again without retrying.
 */
public final class IntervalLeftmostNoRetrySelector implements SequenceScanningSelector {

    private final Constraints constraints;

    public IntervalLeftmostNoRetrySelector(Constraints constraints) {
        this.constraints = constraints;
    }

    @Override
    public String name() {
        return "interval-leftmost-no-retry";
    }

    @Override
    public boolean isExact() {
        return false;
    }

    @Override
    public SelectionResult select(QSequence sequence, Pattern pattern, int[] scanPositions,
                                  List<Occurrence> occurrences, boolean countCrossingPairs) {
        List<int[]> matched = calcSupport(sequence.itemsView(), pattern.itemsView(), constraints);
        List<Integer> selected = new ArrayList<>(matched.size());
        double total = 0;
        for (int[] tuple : matched) {
            int index = indexOf(tuple, occurrences);
            if (index < 0) {
                throw new IllegalStateException(
                        "The leftmost scan matched " + Arrays.toString(tuple) + " for pattern " + pattern
                                + " in sequence " + sequence.sequenceId() + ", but the enumerated list has"
                                + " no such occurrence. The scan and the enumerator disagree about the"
                                + " constraints.");
            }
            selected.add(index);
            total += occurrences.get(index).utility();
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(total, selected.size(), List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences), occurrences.size(), crossing, false);
    }

    /** Calc-support: the matched tuples, in the order found. */
    static List<int[]> calcSupport(int[] items, int[] pattern, Constraints constraints) {
        List<int[]> matched = new ArrayList<>();
        int pos = 0;
        while (pos < items.length) {
            int[] tuple = findFirstMatch(items, pattern, pos, constraints);
            if (tuple == null) {
                break;
            }
            matched.add(tuple);
            pos = tuple[tuple.length - 1] + 1;
        }
        return matched;
    }

    /** FindFirstMatch: first placement of every item, or {@code null} when a window is empty. */
    static int[] findFirstMatch(int[] items, int[] pattern, int pos, Constraints constraints) {
        int[] tuple = new int[pattern.length];
        int last = items.length - 1;
        for (int k = 0; k < pattern.length; k++) {
            int windowStart;
            long windowEnd;
            if (k == 0) {
                windowStart = pos;
                windowEnd = last;
            } else {
                int prev = tuple[k - 1];
                windowStart = prev + 1 + constraints.gapMin();
                windowEnd = Math.min(last, Math.min((long) prev + 1 + constraints.gapMax(),
                        (long) tuple[0] + constraints.spanMax() - 1));
            }
            int next = -1;
            for (int t = windowStart; t <= last; t++) {
                if (items[t] == pattern[k]) {
                    next = t;
                    break;
                }
            }
            if (next < 0 || next > windowEnd) {
                return null;
            }
            tuple[k] = next;
        }
        if (!constraints.spanOk(tuple[0], tuple[pattern.length - 1])) {
            return null;
        }
        return tuple;
    }

    private static int indexOf(int[] tuple, List<Occurrence> occurrences) {
        int end = tuple[tuple.length - 1];
        for (int j = 0; j < occurrences.size(); j++) {
            Occurrence o = occurrences.get(j);
            if (o.end() == end && Arrays.equals(o.positions(), tuple)) {
                return j;
            }
        }
        return -1;
    }
}
