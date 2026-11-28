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
import iuauoosp.select.MaxWeightMatchingM2;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The length-two fast path must agree with both the oracle and the general
 * solver on every input, and must hand back anything it cannot handle.
 */
class MatchingFastPathTest {

    private static final Map<Integer, Double> UNIT_PROFITS = Map.of(1, 1.0, 2, 2.5, 3, 1.0);

    @Test
    void agreesWithOracleAndWithTheGeneralSolver() {
        record Setting(Pattern pattern, Constraints constraints, int alphabet) {
        }
        List<Setting> settings = List.of(
                new Setting(new Pattern(1, 2), new Constraints(0, 2, 2, 8), 2),
                new Setting(new Pattern(1, 2), new Constraints(0, 5, 2, 14), 2),
                new Setting(new Pattern(1, 2), new Constraints(0, 1, 2, 3), 2),
                new Setting(new Pattern(1, 3), new Constraints(0, 3, 2, 10), 3),
                // Both endpoints carry the same item, so the bipartition usually
                // fails and the call has to be delegated.
                new Setting(new Pattern(1, 1), new Constraints(0, 3, 2, 10), 2),
                new Setting(new Pattern(2, 2), new Constraints(0, 2, 2, 6), 3));

        Random random = new Random(20260807L);
        int checked = 0;
        int delegated = 0;

        for (Setting setting : settings) {
            WmnosWindowDP general = new WmnosWindowDP(setting.constraints());
            MaxWeightMatchingM2 fastPath = new MaxWeightMatchingM2(general);
            ExhaustiveSelector oracle = new ExhaustiveSelector(20);

            for (int trial = 0; trial < 400; trial++) {
                int length = 5 + random.nextInt(9);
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
                if (!MaxWeightMatchingM2.applies(occurrences)) {
                    delegated++;
                }

                SelectionResult best = oracle.select(occurrences, false);
                SelectionResult matched = fastPath.select(occurrences, false);
                SelectionResult window = general.select(occurrences, false);

                assertEquals(best.totalUtility(), matched.totalUtility(), 1e-9,
                        "the fast path must be exact");
                assertEquals(window.totalUtility(), matched.totalUtility(), 1e-9,
                        "switching the fast path on must not change the value");

                if (!matched.selectedIndices().isEmpty()) {
                    Set<Integer> used = new HashSet<>();
                    double sum = 0;
                    for (int index : matched.selectedIndices()) {
                        Occurrence o = occurrences.get(index);
                        sum += o.utility();
                        for (int position : o.positions()) {
                            assertTrue(used.add(position), "matched set reuses position " + position);
                        }
                    }
                    assertEquals(matched.totalUtility(), sum, 1e-9);
                }
            }
        }
        assertTrue(checked > 1000);
        assertTrue(delegated > 0, "the same-item settings should exercise the delegation path");
    }

    /**
     * Maximum weight, not maximum cardinality: a second occurrence is only taken
     * when it does not displace more utility than it contributes.
     */
    @Test
    void prefersWeightOverCardinality() {
        Constraints constraints = new Constraints(0, 3, 2, 5);
        List<Occurrence> occurrences = enumerate(
                new Pattern(1, 2),
                new int[]{1, 1, 2, 2},
                new double[]{1, 1, 1, 40},
                constraints);

        MaxWeightMatchingM2 fastPath = new MaxWeightMatchingM2(new WmnosWindowDP(constraints));
        SelectionResult matched = fastPath.select(occurrences, false);
        SelectionResult best = new ExhaustiveSelector(20).select(occurrences, false);
        assertEquals(best.totalUtility(), matched.totalUtility(), 1e-9);
    }

    @Test
    void refusesAnApproximateFallback() {
        assertThrows(IllegalArgumentException.class,
                () -> new MaxWeightMatchingM2(new GreedyEarliestFinish()));
    }

    @Test
    void doesNotApplyToLongerPatterns() {
        Constraints constraints = new Constraints(0, 2, 3, 8);
        List<Occurrence> occurrences = enumerate(
                new Pattern(1, 2, 1),
                new int[]{1, 2, 1, 2, 1},
                new double[]{3, 4, 5, 6, 7},
                constraints);
        assertFalse(occurrences.isEmpty());
        assertFalse(MaxWeightMatchingM2.applies(occurrences));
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
