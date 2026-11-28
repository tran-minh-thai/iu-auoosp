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
import iuauoosp.select.AdaptiveExactSelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The adaptive selector must return the same optimum as the window dynamic
 * program on every input, because its only justification is that each route is
 * exact. A route whose condition is subtly wrong would show up as a speed-up,
 * which is the failure mode most likely to be believed rather than investigated.
 */
class AdaptiveSelectorTest {

    /**
     * Random instances across the regimes the routes discriminate on: alphabets
     * that make conflicts common and rare, and gapMax both zero and positive so
     * the endpoint route is exercised and then withheld.
     *
     * <p>The test also counts how many instances took each route and requires the
     * cheap ones to fire at least once. Without that, a bug that disabled the
     * cheap routes entirely would leave every assertion passing on a selector that
     * had quietly become the window dynamic program.
     */
    @Test
    void adaptiveAgreesWithWindowDpAndActuallyUsesItsRoutes() {
        Random random = new Random(20260809);
        Map<AdaptiveExactSelector.Route, Integer> fired = new HashMap<>();
        int compared = 0;

        for (int alphabet : new int[]{2, 12}) {
            for (int gapMax : new int[]{0, 2}) {
                Constraints constraints = new Constraints(0, gapMax, 2, 8);
                for (int trial = 0; trial < 120; trial++) {
                    int length = 6 + random.nextInt(10);
                    int[] items = new int[length];
                    double[] quantities = new double[length];
                    for (int i = 0; i < length; i++) {
                        items[i] = 1 + random.nextInt(alphabet);
                        quantities[i] = 1 + random.nextInt(9);
                    }
                    int m = 2 + random.nextInt(2);
                    int[] pattern = new int[m];
                    for (int j = 0; j < m; j++) {
                        pattern[j] = 1 + random.nextInt(alphabet);
                    }

                    List<Occurrence> occurrences =
                            enumerate(items, quantities, pattern, constraints, alphabet);

                    WmnosWindowDP reference = new WmnosWindowDP(constraints);
                    AdaptiveExactSelector adaptive =
                            new AdaptiveExactSelector(constraints, new WmnosWindowDP(constraints));

                    SelectionResult expected = reference.select(occurrences, false);
                    SelectionResult actual = adaptive.select(occurrences, false);

                    assertEquals(expected.totalUtility(), actual.totalUtility(), 1e-9,
                            "adaptive disagreed with the window DP on "
                                    + describe(items, quantities, pattern, gapMax));
                    assertEquals(expected.selectedCount(), actual.selectedCount(),
                            "adaptive chose a different number of occurrences on "
                                    + describe(items, quantities, pattern, gapMax));
                    assertTrue(actual.exact(), "every adaptive route must report exactness");
                    compared++;

                    for (AdaptiveExactSelector.Route route : AdaptiveExactSelector.Route.values()) {
                        if (adaptive.routeCount(route) > 0) {
                            fired.merge(route, 1, Integer::sum);
                        }
                    }
                }
            }
        }

        assertTrue(compared >= 400, "only " + compared + " instances were compared; a "
                + "vacuous pass is worth nothing");
        for (AdaptiveExactSelector.Route route : AdaptiveExactSelector.Route.values()) {
            assertTrue(fired.getOrDefault(route, 0) > 0,
                    "route " + route + " never fired across " + compared + " instances, so this "
                            + "test never exercised it");
        }
    }

    /** The no-conflict route must take every occurrence when none of them conflict. */
    @Test
    void noConflictRouteTakesEverything() {
        Constraints constraints = new Constraints(0, 2, 2, 8);
        // A B . . A B — two occurrences of AB sharing no position.
        int[] items = {1, 2, 3, 3, 1, 2};
        double[] quantities = {1, 2, 1, 1, 3, 4};
        List<Occurrence> occurrences = enumerate(items, quantities, new int[]{1, 2}, constraints, 3);

        AdaptiveExactSelector adaptive =
                new AdaptiveExactSelector(constraints, new WmnosWindowDP(constraints));
        SelectionResult result = adaptive.select(occurrences, false);

        assertEquals(occurrences.size(), result.selectedCount(),
                "with no conflicts every occurrence is feasible and must be taken");
        assertEquals(1, adaptive.routeCount(AdaptiveExactSelector.Route.NO_CONFLICT));
        assertEquals(0, adaptive.routeCount(AdaptiveExactSelector.Route.WINDOW_DP));
    }

    private static String describe(int[] items, double[] quantities, int[] pattern, int gapMax) {
        return "items=" + java.util.Arrays.toString(items)
                + " q=" + java.util.Arrays.toString(quantities)
                + " pattern=" + java.util.Arrays.toString(pattern)
                + " gapMax=" + gapMax;
    }

    private static List<Occurrence> enumerate(int[] items, double[] quantities, int[] pattern,
                                              Constraints constraints, int alphabet) {
        QSequence sequence = new QSequence(0, items, quantities);
        Map<Integer, Double> profits = new HashMap<>();
        for (int item = 1; item <= alphabet; item++) {
            profits.put(item, 1.0);
        }
        QDatabase db = new QDatabase("t", List.of(sequence), profits);
        OccurrenceEnumerator enumerator = new OccurrenceEnumerator(
                PositionDictionary.build(db), constraints, true, new Counters());
        return new ArrayList<>(enumerator.enumerate(new Pattern(pattern), sequence));
    }
}
