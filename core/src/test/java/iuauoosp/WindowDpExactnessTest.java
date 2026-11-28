// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.ExhaustiveSelector;
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosDP;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This scenario for the sliding-window dynamic program: it must return the true
 * optimum on every input whose span is bounded, and the set it reconstructs must
 * be feasible and worth exactly the value it reports.
 */
class WindowDpExactnessTest {

    private static final Map<Integer, Double> UNIT_PROFITS = Map.of(1, 1.0, 2, 1.0, 3, 1.0);

    /**
     * The instance that refutes the endpoint recurrence. Occurrences (1,3) and
     * (2,4) share no position, so both can be taken; their intervals cross, so
     * an endpoint recurrence keeps only one.
     */
    @Test
    void interleavingCounterexample() {
        Constraints constraints = new Constraints(0, 1, 2, 3);
        List<Occurrence> occurrences = enumerate(
                new Pattern(1, 2),
                new int[]{1, 1, 2, 2, 1, 1},
                new double[]{8, 8, 6, 7, 8, 9},
                constraints);

        double optimum = new ExhaustiveSelector(20).select(occurrences, false).totalUtility();
        double window = new WmnosWindowDP(constraints).select(occurrences, false).totalUtility();
        double endpoint = new WmnosDP().select(occurrences, false).totalUtility();
        double greedy = new GreedyEarliestFinish().select(occurrences, false).totalUtility();

        assertEquals(29.0, optimum, 1e-9);
        assertEquals(29.0, window, 1e-9, "the window recurrence must find the optimum");
        assertEquals(15.0, endpoint, 1e-9, "the endpoint recurrence loses the interleaving pair");
        assertEquals(29.0, greedy, 1e-9, "greedy happens to be optimal here, unlike the endpoint recurrence");
    }

    /**
     * Random sweep against the oracle across pattern lengths, gap widths,
     * alphabet sizes and span bounds. Three separate assertions, because they
     * fail for three different reasons: the value must be optimal, the
     * reconstructed set must be pairwise position-disjoint, and its utility must
     * add up to the reported value.
     */
    @Test
    void matchesOracleOnRandomInstances() {
        record Setting(Pattern pattern, Constraints constraints, int alphabet) {
        }
        List<Setting> settings = List.of(
                new Setting(new Pattern(1, 2), new Constraints(0, 2, 2, 8), 2),
                new Setting(new Pattern(1, 2), new Constraints(0, 5, 2, 12), 2),
                new Setting(new Pattern(1, 2, 1), new Constraints(0, 2, 3, 8), 2),
                new Setting(new Pattern(1, 2, 3), new Constraints(0, 3, 3, 9), 3),
                new Setting(new Pattern(1, 2, 1), new Constraints(0, 0, 3, 4), 2),
                new Setting(new Pattern(1, 2, 1, 2), new Constraints(0, 2, 4, 10), 2));

        Random random = new Random(20260807L);
        ExhaustiveSelector oracle = new ExhaustiveSelector(20);
        int checked = 0;

        for (Setting setting : settings) {
            WmnosWindowDP window = new WmnosWindowDP(setting.constraints()).withReconstruction();
            for (int trial = 0; trial < 500; trial++) {
                int length = 5 + random.nextInt(8);
                int[] items = new int[length];
                double[] quantities = new double[length];
                for (int i = 0; i < length; i++) {
                    items[i] = 1 + random.nextInt(setting.alphabet());
                    quantities[i] = 1 + random.nextInt(9);
                }
                List<Occurrence> occurrences =
                        enumerate(setting.pattern(), items, quantities, setting.constraints());
                if (occurrences.isEmpty() || occurrences.size() > 18) {
                    continue;
                }
                checked++;

                SelectionResult best = oracle.select(occurrences, false);
                SelectionResult actual = window.select(occurrences, false);

                assertEquals(best.totalUtility(), actual.totalUtility(), 1e-9,
                        "window DP must be exact under bounded span");

                Set<Integer> used = new HashSet<>();
                double sum = 0;
                for (int index : actual.selectedIndices()) {
                    Occurrence o = occurrences.get(index);
                    sum += o.utility();
                    for (int position : o.positions()) {
                        assertTrue(used.add(position),
                                "reconstructed set reuses position " + position);
                    }
                }
                assertEquals(actual.totalUtility(), sum, 1e-9,
                        "reconstructed set must be worth the reported value");
                assertEquals(actual.selectedCount(), actual.selectedIndices().size());
            }
        }
        assertTrue(checked > 1000, "the sweep should exercise a meaningful number of instances");
    }

    /**
     * The state-space guard must refuse an oversized window with an explicit
     * error. A run that dies of memory exhaustion instead would be easy to
     * mistake for evidence about the difficulty of the problem.
     */
    @Test
    void refusesOversizedWindowInsteadOfExhaustingMemory() {
        Constraints wide = new Constraints(0, 40, 2, 40);
        int[] items = new int[40];
        double[] quantities = new double[40];
        for (int i = 0; i < 40; i++) {
            items[i] = (i % 2) + 1;
            quantities[i] = 1 + (i % 7);
        }
        List<Occurrence> occurrences = enumerate(new Pattern(1, 2), items, quantities, wide);
        WmnosWindowDP constrained = new WmnosWindowDP(40, 8, false);
        IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, () -> constrained.select(occurrences, false));
        assertTrue(thrown.getMessage().contains("above the limit"));
    }

    private static List<Occurrence> enumerate(Pattern pattern, int[] items, double[] quantities,
                                              Constraints constraints) {
        QSequence sequence = new QSequence(0, items, quantities);
        QDatabase db = new QDatabase("test", List.of(sequence), UNIT_PROFITS);
        PositionDictionary dictionary = PositionDictionary.build(db);
        return new OccurrenceEnumerator(dictionary, constraints, true, new Counters())
                .enumerate(pattern, sequence);
    }
}
