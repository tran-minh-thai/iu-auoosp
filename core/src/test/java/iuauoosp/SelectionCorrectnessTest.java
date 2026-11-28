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
import iuauoosp.select.OccurrenceSelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The correctness oracle and the worked examples of the paper. */
class SelectionCorrectnessTest {

    private static final int ITEM_A = 1;
    private static final int ITEM_B = 2;
    private static final Map<Integer, Double> UNIT_PROFITS = Map.of(ITEM_A, 1.0, ITEM_B, 1.0);

    /**
     * Worked example S2 = A B B with q = (1, 1, 9), pattern AB, gap [0,2],
     * span [2,4]. Occurrence (1,2) is worth 2 and (1,3) is worth 10; they share
     * position 1. Earliest-finish greedy commits to the cheap one and loses 80
     * percent of the achievable utility.
     *
     * <p>This is the counterexample the paper should lead with. It is also the
     * smallest instance on which the weighted problem separates from counting.
     */
    @Test
    void workedExampleS2SeparatesGreedyFromOptimal() {
        List<Occurrence> occurrences = enumerateAB(new int[]{ITEM_A, ITEM_B, ITEM_B}, new double[]{1, 1, 9});

        assertEquals(2, occurrences.size());
        SelectionResult exact = new WmnosDP().select(occurrences, true);
        SelectionResult greedy = new GreedyEarliestFinish().select(occurrences, false);

        assertEquals(10.0, exact.totalUtility(), 1e-9);
        assertEquals(2.0, greedy.totalUtility(), 1e-9);
        assertEquals(0L, exact.crossingCompatiblePairs(),
                "on this instance the endpoint recurrence is provably optimal");
    }

    /**
     * The other worked example of the design note, S3 = A B A B, claims a long
     * occurrence (1,4) worth 20 that beats the two short ones worth 2 each. No
     * assignment of quantities can produce that. Occurrence utility is additive
     * over matched positions, so
     *
     * <pre>
     *   ou(1,4) = u(A)q(1) + u(B)q(4)
     *           &lt;= u(A)q(1) + u(B)q(2) + u(A)q(3) + u(B)q(4) = ou(1,2) + ou(3,4)
     * </pre>
     *
     * because every quantity is strictly positive. On A B A B the greedy
     * solution is therefore always optimal, whatever the quantities, and the
     * example cannot serve as a counterexample. This test pins that down so the
     * claim is not restored later.
     */
    @Test
    void abab_cannotSeparateGreedyFromOptimal() {
        Random random = new Random(20260807L);
        for (int trial = 0; trial < 200; trial++) {
            double[] q = new double[4];
            for (int i = 0; i < 4; i++) {
                q[i] = 1 + random.nextInt(20);
            }
            List<Occurrence> occurrences = enumerateAB(
                    new int[]{ITEM_A, ITEM_B, ITEM_A, ITEM_B}, q,
                    new Constraints(0, 3, 2, 4));
            double exact = new WmnosDP().select(occurrences, false).totalUtility();
            double greedy = new GreedyEarliestFinish().select(occurrences, false).totalUtility();
            assertEquals(exact, greedy, 1e-9,
                    "quantities " + java.util.Arrays.toString(q) + " were expected not to separate the two rules");
        }
    }

    /**
     * The dynamic program is compared against exhaustive enumeration on random
     * instances. Two separate assertions, because they fail for different
     * reasons: the endpoint recurrence may never over-estimate, and it must be
     * exactly optimal on every instance free of crossing-compatible pairs.
     *
     * <p>An instance where the two disagree while crossing-compatible pairs
     * exist is not a bug: it is an empirical counterexample to case (a) of the
     * complexity conjecture, and the test prints it rather than hiding it.
     */
    @Test
    void dpMatchesOracleWhereverTheEndpointLemmaApplies() {
        Random random = new Random(4242L);
        WmnosDP dp = new WmnosDP();
        ExhaustiveSelector oracle = new ExhaustiveSelector(20);
        List<String> counterexamples = new ArrayList<>();

        int trials = 400;
        for (int trial = 0; trial < trials; trial++) {
            int length = 4 + random.nextInt(7);
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int i = 0; i < length; i++) {
                items[i] = random.nextBoolean() ? ITEM_A : ITEM_B;
                quantities[i] = 1 + random.nextInt(9);
            }
            Constraints constraints = new Constraints(0, 2, 2, 6);
            List<Occurrence> occurrences = enumerate(new Pattern(ITEM_A, ITEM_B), items, quantities, constraints);
            if (occurrences.isEmpty() || occurrences.size() > 20) {
                continue;
            }

            SelectionResult exact = dp.select(occurrences, true);
            SelectionResult best = oracle.select(occurrences, false);

            assertTrue(exact.totalUtility() <= best.totalUtility() + 1e-9,
                    "the endpoint recurrence must never exceed the true optimum");

            if (exact.crossingCompatiblePairs() == 0) {
                assertEquals(best.totalUtility(), exact.totalUtility(), 1e-9,
                        "no crossing-compatible pair, so the recurrence must be optimal");
            } else if (best.totalUtility() - exact.totalUtility() > 1e-9) {
                counterexamples.add("items=" + java.util.Arrays.toString(items)
                        + " q=" + java.util.Arrays.toString(quantities)
                        + " dp=" + exact.totalUtility() + " opt=" + best.totalUtility()
                        + " crossingPairs=" + exact.crossingCompatiblePairs());
            }
        }

        if (!counterexamples.isEmpty()) {
            // The count is the finding; the instances are a sample of it. Printing
            // all of them buried the build's own result under a hundred lines, and
            // an operator watching the terminal could not tell a passing build from
            // a failing one.
            System.out.println("Instances where the endpoint recurrence is strictly suboptimal: "
                    + counterexamples.size() + " of " + trials
                    + "; these belong in the complexity discussion. First three:");
            counterexamples.stream().limit(3).forEach(s -> System.out.println("  " + s));
        }
    }

    @Test
    void degenerateInputs() {
        WmnosDP dp = new WmnosDP();
        assertEquals(0.0, dp.select(List.of(), false).totalUtility(), 1e-9);

        List<Occurrence> single = enumerateAB(new int[]{ITEM_A, ITEM_B}, new double[]{3, 4});
        assertEquals(1, single.size());
        assertEquals(7.0, dp.select(single, false).totalUtility(), 1e-9);
        assertEquals(0L, OccurrenceSelector.countCrossingCompatiblePairs(single));
    }

    private static List<Occurrence> enumerateAB(int[] items, double[] quantities) {
        return enumerateAB(items, quantities, new Constraints(0, 2, 2, 4));
    }

    private static List<Occurrence> enumerateAB(int[] items, double[] quantities, Constraints constraints) {
        return enumerate(new Pattern(ITEM_A, ITEM_B), items, quantities, constraints);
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
