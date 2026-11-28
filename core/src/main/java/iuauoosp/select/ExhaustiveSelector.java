// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.List;

/**
 * Correctness oracle for an earlier scenario: branch-and-bound search over every subset of
 * pairwise position-disjoint occurrences, using the true conflict relation.
 *
 * <p>Exponential by construction and therefore restricted to small instances.
 * Its only job is to answer, independently of any lemma, whether the dynamic
 * program returned the optimum. A proof on paper and an oracle in code answer
 * different questions and neither replaces the other: the proof covers all
 * inputs, the oracle covers the code that was actually run.
 */
public final class ExhaustiveSelector implements OccurrenceSelector {

    /** Refuses to run above this many occurrences rather than hanging silently. */
    private final int maxOccurrences;

    public ExhaustiveSelector(int maxOccurrences) {
        this.maxOccurrences = maxOccurrences;
    }

    public ExhaustiveSelector() {
        this(24);
    }

    @Override
    public String name() {
        return "exhaustive-oracle";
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
        if (n > maxOccurrences) {
            throw new IllegalStateException(
                    "Exhaustive oracle refused an instance with " + n
                            + " occurrences (limit " + maxOccurrences
                            + "). Raise the limit deliberately or shrink the instance; "
                            + "do not report the resulting timeout as a property of the problem.");
        }

        boolean[][] conflict = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                boolean c = occurrences.get(i).sharesPositionWith(occurrences.get(j));
                conflict[i][j] = c;
                conflict[j][i] = c;
            }
        }

        double[] suffixSum = new double[n + 1];
        for (int i = n - 1; i >= 0; i--) {
            suffixSum[i] = suffixSum[i + 1] + occurrences.get(i).utility();
        }

        Best best = new Best();
        search(0, 0.0, new ArrayList<>(), occurrences, conflict, suffixSum, best);

        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(
                best.value,
                best.indices.size(),
                List.copyOf(best.indices),
                OccurrenceSelector.maxUtility(occurrences),
                n,
                crossing,
                true);
    }

    private void search(int index,
                        double accumulated,
                        List<Integer> chosen,
                        List<Occurrence> occurrences,
                        boolean[][] conflict,
                        double[] suffixSum,
                        Best best) {
        if (accumulated + suffixSum[index] <= best.value) {
            return;
        }
        if (index == occurrences.size()) {
            if (accumulated > best.value) {
                best.value = accumulated;
                best.indices = new ArrayList<>(chosen);
            }
            return;
        }
        boolean compatible = true;
        for (int c : chosen) {
            if (conflict[c][index]) {
                compatible = false;
                break;
            }
        }
        if (compatible) {
            chosen.add(index);
            search(index + 1, accumulated + occurrences.get(index).utility(),
                    chosen, occurrences, conflict, suffixSum, best);
            chosen.remove(chosen.size() - 1);
        }
        search(index + 1, accumulated, chosen, occurrences, conflict, suffixSum, best);
    }

    private static final class Best {
        double value = 0.0;
        List<Integer> indices = new ArrayList<>();
    }
}
