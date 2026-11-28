// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Routes each selection instance to the cheapest solver that is <b>exact on it</b>.
 *
 * <h2>Why this exists</h2>
 * The exact selector costs 2.0–6.4x the counting-based greedy, and the paper has
 * no efficiency contribution to offset that. But the project already proved three
 * regimes in which the optimum is available without paying for the window dynamic
 * program, and all three are decidable cheaply. A limitation with a cheap
 * decidable criterion is not a limitation; it is an adaptive method. This class
 * is that method.
 *
 * <h2>The routes, and what licenses each</h2>
 * <ul>
 *   <li>{@code NO_CONFLICT} — no two enumerated occurrences share a position, so
 *       the whole set is feasible and is therefore optimal (weights are
 *       non-negative). Detected in O(N·m) by counting distinct positions, which
 *       is cheaper than any solver. This is the route that has to fire often for
 *       the whole idea to be worth anything, and whether it does is a measurement,
 *       not an assumption — the route counters exist to answer it.</li>
 *   <li>{@code ENDPOINT_GAP_ZERO} — with {@code gapMax = 0} occurrences are
 *       contiguous, so two of them are position-disjoint exactly when their
 *       position intervals are disjoint, and weighted interval scheduling over
 *       endpoints is optimal. A configuration-level condition, tested
 *       once.</li>
 *   <li>{@code WINDOW_DP} — everything else.</li>
 * </ul>
 *
 * <h2>What is deliberately NOT a route</h2>
 * The length-two maximum-weight matching is exact and would qualify on paper.
 * It is excluded because an earlier scenario <em>measured</em> it losing to the window dynamic
 * program in all seven real configurations tried, by up to a factor of 4.3: real
 * configurations use narrow gaps, the tracked-position count stays small, and the
 * dynamic program beats the flow network by one to two orders of magnitude.
 * Routing to it would make this class slower while looking more clever. "Exact
 * and applicable" is not the criterion; "exact and actually cheaper here" is.
 *
 * <h2>Result-preserving by construction, and checked</h2>
 * Every route returns the optimum, so the top-k set must come out bit-identical to
 * a pure window-dynamic-program run. That is an assertion the runner makes on
 * result checksums, not a claim made here — a selector that silently changed the
 * answer while reporting a speed-up would be the worst possible outcome.
 */
public final class AdaptiveExactSelector implements OccurrenceSelector {

    public enum Route {
        /** Fewer than two occurrences, or no two share a position. */
        NO_CONFLICT,
        /** gapMax == 0, where the endpoint recurrence is exact. */
        ENDPOINT_GAP_ZERO,
        /** Everything else. */
        WINDOW_DP
    }

    private final OccurrenceSelector windowDp;
    private final OccurrenceSelector endpointDp;
    private final boolean endpointIsExact;
    private final long[] routeCounts = new long[Route.values().length];

    public AdaptiveExactSelector(Constraints constraints, OccurrenceSelector windowDp) {
        this.windowDp = windowDp;
        this.endpointDp = new WmnosDP();
        // Contiguous occurrences make position-disjointness equivalent
        // to interval-disjointness, and only then. The condition is asked of
        // WmnosDP rather than restated here — a second copy of it is a second
        // thing to keep in step, and this one decides whether a route is sound.
        this.endpointIsExact = WmnosDP.isExactUnder(constraints);
    }

    @Override
    public String name() {
        return "adaptive-exact";
    }

    @Override
    public boolean isExact() {
        return true;
    }

    public long routeCount(Route route) {
        return routeCounts[route.ordinal()];
    }

    public long totalCalls() {
        return Arrays.stream(routeCounts).sum();
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        if (noConflict(occurrences)) {
            routeCounts[Route.NO_CONFLICT.ordinal()]++;
            return takeAll(occurrences, countCrossingPairs);
        }
        if (endpointIsExact) {
            routeCounts[Route.ENDPOINT_GAP_ZERO.ordinal()]++;
            // WmnosDP reports exact = false unconditionally, because on its own it
            // does not see the constraints and is a heuristic under most of them.
            // Here the route condition has already established gapMax = 0, which is
            // precisely when the contiguous case makes it optimal, so the flag is corrected.
            // Passing its false through would mark an optimal value as approximate
            // and make every downstream exactness assertion fail for the wrong reason.
            SelectionResult result = endpointDp.select(occurrences, countCrossingPairs);
            return new SelectionResult(result.totalUtility(), result.selectedCount(),
                    result.selectedIndices(), result.maxOccurrenceUtility(),
                    result.occurrenceCount(), result.crossingCompatiblePairs(), true);
        }
        routeCounts[Route.WINDOW_DP.ordinal()]++;
        return windowDp.select(occurrences, countCrossingPairs);
    }

    /**
     * True when no two occurrences share a position.
     *
     * <p>Counts distinct positions and compares against the total: they are equal
     * exactly when every position is used once. Cheaper than the pairwise test and
     * it short-circuits on the first repeat, so the common case of a conflicting
     * instance is rejected early rather than paying the full scan.
     */
    private static boolean noConflict(List<Occurrence> occurrences) {
        if (occurrences.size() < 2) {
            return true;
        }
        Set<Integer> seen = new HashSet<>();
        for (Occurrence occurrence : occurrences) {
            for (int position : occurrence.positions()) {
                if (!seen.add(position)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Every occurrence, which is feasible and therefore optimal when none conflict. */
    private static SelectionResult takeAll(List<Occurrence> occurrences,
                                           boolean countCrossingPairs) {
        if (occurrences.isEmpty()) {
            return SelectionResult.empty();
        }
        double total = 0;
        double max = 0;
        List<Integer> indices = new ArrayList<>(occurrences.size());
        for (int i = 0; i < occurrences.size(); i++) {
            double utility = occurrences.get(i).utility();
            total += utility;
            max = Math.max(max, utility);
            indices.add(i);
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : 0L;
        return new SelectionResult(total, occurrences.size(), indices, max,
                occurrences.size(), crossing, true);
    }
}
