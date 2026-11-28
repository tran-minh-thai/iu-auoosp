// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.bound.NoAuubBound1;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.Carrier;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.ExhaustiveSelector;
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The upper bound must never fall below the exact average utility of the pattern
 * it is evaluated on, nor below that of any extension of it. Pruning a subtree on
 * a bound that under-estimates loses genuine top-k patterns silently.
 *
 * <p>The check enumerates every pattern up to a small length on small random
 * databases and compares against exact values computed with the window dynamic
 * program, so it covers the pattern-extension direction rather than only the
 * single-pattern direction.
 */
class BoundSafetyTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength, int databases) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 8), 2, 3, 30),
            new Setting(new Constraints(0, 1, 2, 4), 2, 3, 30),
            new Setting(new Constraints(0, 3, 3, 10), 3, 3, 20),
            // minSpan exceeds the shorter pattern lengths: the regime where any
            // quantity read off the parent occurrence list becomes unusable.
            new Setting(new Constraints(0, 2, 4, 9), 2, 4, 20),
            new Setting(new Constraints(0, 0, 2, 6), 2, 4, 20));

    @Test
    void boundNeverUnderEstimatesAnyExtension() {
        Random random = new Random(20260807L);
        int pairsChecked = 0;

        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < setting.databases(); trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet());
                PositionDictionary dictionary = PositionDictionary.build(db);
                NoAuubBound1 bound = new NoAuubBound1(db);
                List<Pattern> patterns = allPatterns(setting.alphabet(), setting.maxLength());

                Map<Pattern, Double> exact = new HashMap<>();
                Map<Pattern, Double> bounds = new HashMap<>();
                for (Pattern p : patterns) {
                    // The bound consumes the prefix-closed carrier; the exact value
                    // consumes the minSpan-filtered occurrence list. Feeding the
                    // occurrence list to the bound is the unsound variant this test
                    // exists to keep out.
                    Carrier carrier =
                            enumerate(db, dictionary, setting.constraints().withoutMinSpan(), p);
                    Carrier occurrences =
                            enumerate(db, dictionary, setting.constraints(), p);
                    exact.put(p, exactAverageUtility(occurrences, setting.constraints(), p));
                    bounds.put(p, bound.bound(p, carrier));
                }

                for (Pattern p : patterns) {
                    for (Pattern extension : patterns) {
                        if (!isPrefix(p, extension)) {
                            continue;
                        }
                        pairsChecked++;
                        assertTrue(exact.get(extension) <= bounds.get(p) + 1e-9,
                                () -> "bound(" + p + ")=" + bounds.get(p)
                                        + " under-estimated AU(" + extension + ")=" + exact.get(extension));
                    }
                }
            }
        }
        assertTrue(pairsChecked > 5000, "the sweep should cover a meaningful number of extension pairs");
    }

    /**
     * Records why earliest-finish greedy is not admissible as the cardinality
     * bound: it is not cardinality-optimal once occurrences interleave, so using
     * it would make the bound under-estimate. The test asserts the failure exists
     * rather than asserting it does not, because the point is to keep the option
     * from being reintroduced as an optimisation.
     *
     * <p>The witness below is asserted on its own, not only found by the sweep. A
     * test that searches randomly for a counterexample passes or fails with the
     * seed, and the fact being pinned here is not a fact about a seed.
     */
    @Test
    void greedyUndercountsOnTheRecordedWitness() {
        Constraints constraints = new Constraints(0, 2, 3, 8);
        int[] items = {1, 2, 1, 2, 2, 1, 1, 1, 2, 1, 1};
        double[] quantities = new double[items.length];
        Arrays.fill(quantities, 1.0);
        QSequence sequence = new QSequence(0, items, quantities);
        QDatabase db = new QDatabase("witness", List.of(sequence), Map.of(1, 1.0, 2, 1.0));
        List<Occurrence> occurrences = new OccurrenceEnumerator(
                PositionDictionary.build(db), constraints, true, new Counters())
                .enumerate(new Pattern(1, 2, 1), sequence);
        List<Occurrence> unitWeighted = new ArrayList<>();
        for (Occurrence o : occurrences) {
            unitWeighted.add(new Occurrence(o.positions(), 1.0));
        }
        assertEquals(2, new GreedyEarliestFinish().select(occurrences, false).selectedCount());
        assertEquals(3, new ExhaustiveSelector(64).select(unitWeighted, false).selectedCount());
    }

    @Test
    void greedyCardinalityIsNotAnUpperBound() {
        Constraints constraints = new Constraints(0, 2, 3, 8);
        Random random = new Random(23L);
        ExhaustiveSelector oracle = new ExhaustiveSelector(20);
        GreedyEarliestFinish greedy = new GreedyEarliestFinish();
        int undercounts = 0;
        int checked = 0;

        // The whole sweep runs: stopping at the first undercount would leave
        // `checked` at whatever the first hit happened to cost, which is not a
        // sample size. The rate is the thing worth reporting anyway.
        for (int trial = 0; trial < 3000; trial++) {
            int length = 5 + random.nextInt(9);
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int i = 0; i < length; i++) {
                items[i] = 1 + random.nextInt(2);
                quantities[i] = 1 + random.nextInt(9);
            }
            QSequence sequence = new QSequence(0, items, quantities);
            QDatabase db = new QDatabase("t", List.of(sequence), Map.of(1, 1.0, 2, 1.0));
            List<Occurrence> occurrences = new OccurrenceEnumerator(
                    PositionDictionary.build(db), constraints, true, new Counters())
                    .enumerate(new Pattern(1, 2, 1), sequence);
            if (occurrences.isEmpty() || occurrences.size() > 18) {
                continue;
            }
            checked++;
            List<Occurrence> unitWeighted = new ArrayList<>();
            for (Occurrence o : occurrences) {
                unitWeighted.add(new Occurrence(o.positions(), 1.0));
            }
            int maximum = oracle.select(unitWeighted, false).selectedCount();
            if (greedy.select(occurrences, false).selectedCount() < maximum) {
                undercounts++;
            }
        }
        assertTrue(checked > 100);
        assertTrue(undercounts > 0,
                "greedy is expected to undercount on some instance; if this ever stops holding, "
                        + "revisit the rejection recorded in NoAuubBound1");
    }

    private static QDatabase randomDatabase(Random random, int alphabet) {
        Map<Integer, Double> external = new HashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0 + random.nextInt(5));
        }
        int sequenceCount = 1 + random.nextInt(3);
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < sequenceCount; i++) {
            int length = 6 + random.nextInt(6);
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int k = 0; k < length; k++) {
                items[k] = 1 + random.nextInt(alphabet);
                quantities[k] = 1 + random.nextInt(9);
            }
            sequences.add(new QSequence(i, items, quantities));
        }
        return new QDatabase("random", sequences, external);
    }

    private static List<Pattern> allPatterns(int alphabet, int maxLength) {
        List<Pattern> patterns = new ArrayList<>();
        for (int x = 1; x <= alphabet; x++) {
            patterns.add(new Pattern(x));
        }
        for (int length = 1; length < maxLength; length++) {
            List<Pattern> next = new ArrayList<>();
            for (Pattern p : patterns) {
                if (p.length() == length) {
                    for (int x = 1; x <= alphabet; x++) {
                        next.add(p.extend(x));
                    }
                }
            }
            patterns.addAll(next);
        }
        return patterns;
    }

    private static Carrier enumerate(QDatabase db, PositionDictionary dictionary,
                                     Constraints constraints, Pattern pattern) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        Carrier.Builder builder = new Carrier.Builder();
        for (QSequence s : db.sequences()) {
            builder.add(s.sequenceId(), enumerator.enumerate(pattern, s));
        }
        return builder.build();
    }

    private static double exactAverageUtility(Carrier occurrences,
                                              Constraints constraints, Pattern pattern) {
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double total = 0;
        for (int i = 0; i < occurrences.size(); i++) {
            total += solver.select(occurrences.occurrences(i), false).totalUtility();
        }
        return total / pattern.length();
    }

    private static boolean isPrefix(Pattern shorter, Pattern longer) {
        if (longer.length() < shorter.length()) {
            return false;
        }
        for (int j = 0; j < shorter.length(); j++) {
            if (shorter.itemAt(j) != longer.itemAt(j)) {
                return false;
            }
        }
        return true;
    }
}
