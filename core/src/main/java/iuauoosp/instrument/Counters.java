// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Machine-invariant measurements. Every field here has the same value on any
 * machine, so a table built from them needs no hardware declaration.
 *
 * <p>Anything whose value depends on the host — wall time, CPU time, peak
 * memory, speedup factors, timeout status — belongs to {@link PhaseTimer} and
 * must be read off the declared machine. The two are kept in separate classes
 * so that a number cannot quietly migrate from one category to the other.
 */
public final class Counters {

    private long candidatesGenerated;
    private long selectorCalls;
    private long occurrencesEnumerated;
    private long nodesVisited;
    private long prunedByBound;
    private long boundSafetyViolations;
    private long crossingCompatiblePairs;
    private long instancesWithCrossingPairs;
    private long instancesEvaluated;
    private long skippedExactEvaluation;
    private long raisingPairsEvaluated;
    private long raisingPairsSkippedByBound;
    private long raisingPairsSkippedByCap;
    private double thresholdAfterRaising;

    /** Sum over evaluated candidates of (optimal - greedy) / optimal. */
    private double deltaGreedySum;
    private long deltaGreedyPositiveCount;
    private double deltaGreedyMax;

    public void addCandidate() {
        candidatesGenerated++;
    }

    public void addSelectorCall() {
        selectorCalls++;
    }

    public void addOccurrencesEnumerated(long n) {
        occurrencesEnumerated += n;
    }

    public void addNodeVisited() {
        nodesVisited++;
    }

    public void addPruned() {
        prunedByBound++;
    }

    /**
     * A candidate whose exact evaluation was skipped because the prefix bound
     * already put it below the dynamic threshold. Its subtree is still explored.
     */
    public void addSkippedExactEvaluation() {
        skippedExactEvaluation++;
    }

    /**
     * Coverage of the threshold-raising pass. The two skip counts are reported
     * separately because they mean different things: stopping on the bound is the
     * strategy working, hitting the cap is coverage the run did not have.
     */
    public void recordThresholdRaising(iuauoosp.miner.ThresholdRaiser.Outcome outcome) {
        raisingPairsEvaluated = outcome.pairsEvaluated();
        raisingPairsSkippedByBound = outcome.pairsSkippedByBound();
        raisingPairsSkippedByCap = outcome.pairsSkippedByCap();
        thresholdAfterRaising = outcome.thresholdAfter();
    }

    /**
     * Records one observation of bound versus exact value. A violation means the
     * bound under-estimated, which contradicts its safety statement; the run
     * should be treated as invalid rather than reported.
     */
    public void observeBound(double boundValue, double exactValue) {
        if (boundValue + 1e-9 < exactValue) {
            boundSafetyViolations++;
        }
    }

    public void observeCrossingPairs(long pairs) {
        if (pairs < 0) {
            return;
        }
        crossingCompatiblePairs += pairs;
        if (pairs > 0) {
            instancesWithCrossingPairs++;
        }
    }

    /**
     * Relative gap between the selector under test and earliest-finish greedy.
     * The value is signed: a negative delta means the selector under test did
     * worse than greedy, which the endpoint dynamic program does on instances
     * with interleaving occurrences. Recording the sign is the point; clamping
     * it would hide exactly the case that matters.
     */
    public void observeSelectorGapAgainstGreedy(double selectorValue, double greedyValue) {
        instancesEvaluated++;
        if (selectorValue <= 0) {
            return;
        }
        double delta = (selectorValue - greedyValue) / selectorValue;
        deltaGreedySum += delta;
        deltaGreedyMax = Math.max(deltaGreedyMax, delta);
        if (delta > 1e-12) {
            deltaGreedyPositiveCount++;
        }
    }

    public long boundSafetyViolations() {
        return boundSafetyViolations;
    }

    /** Ordered map written verbatim into the self-describing result rows. */
    public Map<String, Object> asRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("candidates_generated", candidatesGenerated);
        row.put("selector_calls", selectorCalls);
        row.put("occurrences_enumerated", occurrencesEnumerated);
        row.put("nodes_visited", nodesVisited);
        row.put("pruned_by_bound", prunedByBound);
        row.put("skipped_exact_evaluation", skippedExactEvaluation);
        row.put("raising_pairs_evaluated", raisingPairsEvaluated);
        row.put("raising_pairs_skipped_by_bound", raisingPairsSkippedByBound);
        row.put("raising_pairs_skipped_by_cap", raisingPairsSkippedByCap);
        row.put("threshold_after_raising", thresholdAfterRaising);
        row.put("bound_safety_violations", boundSafetyViolations);
        row.put("crossing_compatible_pairs", crossingCompatiblePairs);
        row.put("instances_with_crossing_pairs", instancesWithCrossingPairs);
        row.put("instances_evaluated", instancesEvaluated);
        row.put("delta_greedy_mean", instancesEvaluated == 0 ? 0.0 : deltaGreedySum / instancesEvaluated);
        row.put("delta_greedy_positive_count", deltaGreedyPositiveCount);
        row.put("delta_greedy_max", deltaGreedyMax);
        return row;
    }
}
