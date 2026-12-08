// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Exact solver for WMNOS under a bounded span. This is the main algorithm.
 *
 * <p><b>Why an endpoint recurrence is not enough.</b> Two occurrences conflict
 * when they share a position, not when their position intervals intersect. Once
 * {@code gapMax >= 1} occurrences interleave, the two relations differ, and a
 * recurrence that only remembers where the previous occurrence ended discards
 * feasible solutions. See {@link WmnosDP} for the counterexample.
 *
 * <p><b>The state that does suffice.</b> Every occurrence spans at most
 * {@code W = spanMax} positions, so an occurrence ending after position t can
 * only touch positions greater than {@code t - W}. Carrying the set of positions
 * already consumed inside the trailing window of width W therefore separates the
 * past from the future completely. Sweeping the distinct end positions in
 * ascending order and taking, at each one, either nothing or a single occurrence
 * ending there — two occurrences ending at the same position always share that
 * position — gives an exact algorithm.
 *
 * <p><b>Two facts that make the sweep cheap.</b> First, only positions that some
 * occurrence actually uses need a bit; on sparse data that is far fewer than W.
 * Second, because the window slides strictly to the right, the positions leaving
 * it are always a prefix of the tracked list, so translating a state from one
 * step to the next is a single right shift. A position that leaves the window can
 * never be referenced again, so forgetting it is safe.
 *
 * <p><b>Complexity.</b> O(sum over end positions of 2^b times the number of
 * occurrences ending there), with b the number of tracked positions inside the
 * window, b &lt;= W. Polynomial in the sequence length and in N for any fixed W,
 * and fixed-parameter tractable in W. Since span is a parameter of the problem
 * statement rather than an assumption added here, this covers every reported
 * configuration.
 *
 * <p>Reconstruction of the chosen set costs back-pointers proportional to the
 * state space and is off by default: mining needs the optimal value and the
 * cardinality, not the set. It is switched on for correctness checking and for
 * the worked-example traces.
 */
public final class WmnosWindowDP implements OccurrenceSelector {

    /**
     * Refuses to allocate beyond 2^maxTrackedPositions states. A run that
     * exceeds it must be reconfigured deliberately; it must not be reported as
     * evidence about the hardness of the problem.
     */
    public static final int DEFAULT_MAX_TRACKED_POSITIONS = 24;

    /**
     * Receives the tracked-position count of every window the algorithm builds.
     *
     * <p>The exactness theorem states the cost as FPT in the span W, but the cost the machine
     * actually pays is 2^b where b is the number of <em>relevant</em> positions
     * inside the window — positions no occurrence touches are never tracked. That
     * b is far below W on sparse data is the whole reason the algorithm runs, so
     * the paper has to show the measured b rather than only the W of the bound
     * (rule 1.2.6: a self-proved bound must be evaluated on the configuration
     * actually being run).
     *
     * <p>Null by default. It is read straight off the live algorithm rather than
     * recomputed by a probe, because a probe that re-derives the window is a
     * second place for the two to drift, and the number would then describe the
     * probe instead of the algorithm.
     */
    public interface WindowObserver {
        void onWindow(int trackedPositions, int occurrencesEndingHere);

        /**
         * Called once the states of a window are filled: how many of its
         * {@code 2^trackedPositions} states hold a reachable value. Read off the table the
         * algorithm built, not recomputed. Counting costs one pass over the table, so it is
         * done only when an observer is attached.
         */
        default void onLiveStates(int trackedPositions, long liveStates) {
        }
    }

    private final int spanMax;
    private final int maxTrackedPositions;
    private final boolean reconstruct;
    private WindowObserver windowObserver;

    public WmnosWindowDP(Constraints constraints) {
        this(constraints.spanMax(), DEFAULT_MAX_TRACKED_POSITIONS, false);
    }

    public WmnosWindowDP(int spanMax, int maxTrackedPositions, boolean reconstruct) {
        if (spanMax <= 0) {
            throw new IllegalArgumentException("spanMax must be positive");
        }
        this.spanMax = spanMax;
        this.maxTrackedPositions = maxTrackedPositions;
        this.reconstruct = reconstruct;
    }

    /** Attaches the observer of {@link WindowObserver}; returns {@code this} for chaining. */
    public WmnosWindowDP observingWindows(WindowObserver observer) {
        this.windowObserver = observer;
        return this;
    }

    /** Variant that also returns the chosen occurrences; used by the correctness scenario. */
    public WmnosWindowDP withReconstruction() {
        return new WmnosWindowDP(spanMax, maxTrackedPositions, true);
    }

    @Override
    public String name() {
        return "window-dp";
    }

    @Override
    public boolean isExact() {
        return true;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        int n = occurrences.size();
        if (n == 0) {
            return SelectionResult.empty();
        }

        int[] order = sortedByEnd(occurrences);
        int[] relevantPositions = distinctPositions(occurrences);

        // Window state, rebuilt at every distinct end position.
        int[] tracked = new int[0];          // positions currently tracked, ascending
        double[] value = {0.0};              // value[state]
        int[] count = {0};                   // cardinality of the best solution for state
        List<Step> trace = reconstruct ? new ArrayList<>() : null;

        int cursor = 0;
        while (cursor < n) {
            int end = occurrences.get(order[cursor]).end();
            int windowStart = end - spanMax + 1;

            int[] nextTracked = positionsInWindow(relevantPositions, windowStart, end);
            if (nextTracked.length > maxTrackedPositions) {
                throw new IllegalStateException(
                        "Window at position " + end + " tracks " + nextTracked.length
                                + " positions, above the limit of " + maxTrackedPositions
                                + ". Reduce spanMax or raise the limit deliberately.");
            }

            // Occurrences ending here are counted alongside b: the per-window
            // cost is 2^b times that count, so reporting b alone would describe
            // only half of it.
            int groupSize = 0;
            for (int g = cursor; g < n && occurrences.get(order[g]).end() == end; g++) {
                groupSize++;
            }
            if (windowObserver != null) {
                windowObserver.onWindow(nextTracked.length, groupSize);
            }

            int dropped = countDropped(tracked, windowStart);
            double[] nextValue = new double[1 << nextTracked.length];
            int[] nextCount = new int[nextValue.length];
            Arrays.fill(nextValue, Double.NEGATIVE_INFINITY);
            int[] fromState = reconstruct ? new int[nextValue.length] : null;
            int[] takenOccurrence = reconstruct ? new int[nextValue.length] : null;
            if (reconstruct) {
                Arrays.fill(fromState, -1);
                Arrays.fill(takenOccurrence, -1);
            }

            // Occurrences ending exactly at this position.
            int groupEnd = cursor;
            while (groupEnd < n && occurrences.get(order[groupEnd]).end() == end) {
                groupEnd++;
            }

            for (int state = 0; state < value.length; state++) {
                if (value[state] == Double.NEGATIVE_INFINITY) {
                    continue;
                }
                // Positions leaving the window are a prefix of the tracked list,
                // so the surviving bits shift down by exactly that many places.
                int carried = state >>> dropped;
                relax(nextValue, nextCount, fromState, takenOccurrence,
                        carried, value[state], count[state], state, -1);

                for (int g = cursor; g < groupEnd; g++) {
                    int occurrenceIndex = order[g];
                    int mask = maskOf(occurrences.get(occurrenceIndex), nextTracked, windowStart, end);
                    if ((carried & mask) != 0) {
                        continue;
                    }
                    relax(nextValue, nextCount, fromState, takenOccurrence,
                            carried | mask,
                            value[state] + occurrences.get(occurrenceIndex).utility(),
                            count[state] + 1,
                            state, occurrenceIndex);
                }
            }

            if (windowObserver != null) {
                long live = 0;
                for (double v : nextValue) {
                    if (v != Double.NEGATIVE_INFINITY) {
                        live++;
                    }
                }
                windowObserver.onLiveStates(nextTracked.length, live);
            }
            if (reconstruct) {
                trace.add(new Step(nextTracked.length, fromState, takenOccurrence));
            }
            tracked = nextTracked;
            value = nextValue;
            count = nextCount;
            cursor = groupEnd;
        }

        int bestState = 0;
        for (int state = 1; state < value.length; state++) {
            if (value[state] > value[bestState]) {
                bestState = state;
            }
        }

        List<Integer> selected = reconstruct ? reconstructPath(trace, bestState) : List.of();
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;

        return new SelectionResult(
                value[bestState],
                count[bestState],
                selected,
                OccurrenceSelector.maxUtility(occurrences),
                n,
                crossing,
                true);
    }

    private static void relax(double[] value, int[] count, int[] fromState, int[] takenOccurrence,
                              int state, double candidateValue, int candidateCount,
                              int previousState, int occurrenceIndex) {
        if (candidateValue > value[state]) {
            value[state] = candidateValue;
            count[state] = candidateCount;
            if (fromState != null) {
                fromState[state] = previousState;
                takenOccurrence[state] = occurrenceIndex;
            }
        }
    }

    private static int[] sortedByEnd(List<Occurrence> occurrences) {
        Integer[] boxed = new Integer[occurrences.size()];
        for (int i = 0; i < boxed.length; i++) {
            boxed[i] = i;
        }
        Arrays.sort(boxed, (a, b) -> Integer.compare(occurrences.get(a).end(), occurrences.get(b).end()));
        int[] order = new int[boxed.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = boxed[i];
        }
        return order;
    }

    private static int[] distinctPositions(List<Occurrence> occurrences) {
        java.util.TreeSet<Integer> positions = new java.util.TreeSet<>();
        for (Occurrence o : occurrences) {
            for (int p : o.positions()) {
                positions.add(p);
            }
        }
        int[] out = new int[positions.size()];
        int i = 0;
        for (int p : positions) {
            out[i++] = p;
        }
        return out;
    }

    private static int[] positionsInWindow(int[] relevantPositions, int windowStart, int windowEnd) {
        int from = lowerBound(relevantPositions, windowStart);
        int to = upperBound(relevantPositions, windowEnd);
        return Arrays.copyOfRange(relevantPositions, from, to);
    }

    private static int countDropped(int[] tracked, int windowStart) {
        int dropped = 0;
        while (dropped < tracked.length && tracked[dropped] < windowStart) {
            dropped++;
        }
        return dropped;
    }

    private static int maskOf(Occurrence occurrence, int[] tracked, int windowStart, int windowEnd) {
        int mask = 0;
        for (int p : occurrence.positions()) {
            if (p < windowStart || p > windowEnd) {
                throw new IllegalStateException(
                        "Occurrence " + occurrence + " leaves the window [" + windowStart + ","
                                + windowEnd + "]; its span exceeds spanMax, which the enumerator should "
                                + "have rejected.");
            }
            int bit = Arrays.binarySearch(tracked, p);
            mask |= 1 << bit;
        }
        return mask;
    }

    private static List<Integer> reconstructPath(List<Step> trace, int finalState) {
        List<Integer> selected = new ArrayList<>();
        int state = finalState;
        for (int step = trace.size() - 1; step >= 0; step--) {
            Step s = trace.get(step);
            int taken = s.takenOccurrence[state];
            if (taken >= 0) {
                selected.add(taken);
            }
            state = s.fromState[state];
        }
        Collections.reverse(selected);
        return List.copyOf(selected);
    }

    private static int lowerBound(int[] sorted, int key) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] < key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static int upperBound(int[] sorted, int key) {
        int lo = 0;
        int hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] <= key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private record Step(int trackedCount, int[] fromState, int[] takenOccurrence) {
    }
}
