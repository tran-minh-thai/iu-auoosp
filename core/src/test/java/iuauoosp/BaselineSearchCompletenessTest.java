// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.compare.RankingComparison;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The search returns the true top-k under the measure each selector defines,
 * heuristic selectors included.
 *
 * <p>A baseline is only a baseline if the miner finds the patterns its own
 * measure ranks highest. The bounds stay safe for a heuristic selector — its
 * value never exceeds the optimum they bound — but the prefix bound used to be
 * overwritten with whatever the selector returned, which is sound only for an
 * exact selector. This test compares the mined top-k against the top-k found by
 * evaluating every pattern, for the exact selector as a control and for both
 * heuristic selectors.
 */
class BaselineSearchCompletenessTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength, int k) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 1, 2, 6), 4, 3, 12),
            new Setting(new Constraints(0, 2, 2, 8), 3, 3, 5),
            new Setting(new Constraints(0, 1, 2, 5), 3, 3, 8),
            new Setting(new Constraints(0, 3, 2, 10), 2, 4, 6),
            new Setting(new Constraints(0, 2, 3, 7), 3, 3, 4));

    private static final int DATABASES_PER_SETTING = 40;

    @Test
    void minedTopKEqualsExhaustiveTopKForEverySelector() {
        Random random = new Random(20260925L);
        Map<MinerConfig.SelectorKind, Integer> compared = new HashMap<>();
        int differsFromExact = 0;
        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < DATABASES_PER_SETTING; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet());
                List<Double> exactTop = null;
                for (MinerConfig.SelectorKind kind : List.of(MinerConfig.SelectorKind.WINDOW_DP,
                        MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH,
                        MinerConfig.SelectorKind.QUEUE_TRAVERSAL)) {
                    MinerConfig config = new MinerConfig();
                    config.constraints = setting.constraints();
                    config.k = setting.k();
                    config.maxPatternLength = setting.maxLength();
                    config.selector = kind;
                    RankingComparison.Scored scored = RankingComparison.mine(db, config);

                    List<Double> mined = new ArrayList<>();
                    for (Pattern p : scored.ranking()) {
                        mined.add(round(scored.scoreOf(p)));
                    }
                    List<Double> all = new ArrayList<>();
                    for (Pattern p : allPatterns(setting.alphabet(), setting.maxLength())) {
                        double au = scored.scoreOf(p);
                        if (au > 0) {
                            all.add(round(au));
                        }
                    }
                    all.sort(Comparator.reverseOrder());
                    List<Double> truth = all.subList(0, Math.min(setting.k(), all.size()));
                    List<Double> minedPositive = mined.stream().filter(v -> v > 0)
                            .sorted(Comparator.reverseOrder()).toList();
                    assertEquals(truth, minedPositive, kind + " on setting " + setting + ", trial "
                            + trial + ": the search missed a pattern its own measure ranks in the top "
                            + setting.k());
                    compared.merge(kind, 1, Integer::sum);
                    if (kind == MinerConfig.SelectorKind.WINDOW_DP) {
                        exactTop = truth;
                    } else if (!truth.equals(exactTop)) {
                        differsFromExact++;
                    }
                }
            }
        }
        int expected = SETTINGS.size() * DATABASES_PER_SETTING;
        for (MinerConfig.SelectorKind kind : compared.keySet()) {
            assertEquals(expected, compared.get(kind), "comparisons for " + kind);
        }
        // Not vacuous: on a good share of databases a heuristic's top-k values differ
        // from the exact ones, so the heuristic arms are not the exact arm in disguise.
        assertTrue(differsFromExact >= expected / 4,
                "heuristic top-k differed from the exact one on only " + differsFromExact
                        + " of " + (2 * expected) + " heuristic comparisons");
    }

    /**
     * The database on which overwriting the prefix bound with the greedy value
     * drops a top-12 pattern: {@code [4 4 3]}, average utility 51.33, replaced by one
     * of 51.0. Found by searching random databases with the exactness check removed
     * (2026-09-25). The random settings above passed with the flaw present, so
     * this case is what lets the test fail when the check is taken out again.
     */
    @Test
    void theHeuristicValueMustNotReplaceThePrefixBound() {
        List<QSequence> sequences = List.of(
                new QSequence(0, new int[] {2, 1, 3, 2, 3, 3, 4, 1, 3, 4, 4, 3, 3, 3, 3, 1, 4},
                        new double[] {2, 10, 2, 1, 19, 2, 11, 2, 2, 2, 2, 18, 16, 13, 4, 2, 18}),
                new QSequence(1, new int[] {2, 4, 2, 3, 3, 3, 1, 3, 3, 4, 4, 1, 4, 3, 1},
                        new double[] {1, 2, 2, 2, 19, 19, 1, 3, 7, 1, 20, 15, 20, 4, 1}),
                new QSequence(2, new int[] {1, 4, 4, 4, 1, 1, 4, 3, 4, 2, 4, 2},
                        new double[] {12, 1, 2, 6, 2, 1, 17, 9, 2, 16, 10, 20}));
        QDatabase db = new QDatabase("prefix-bound-counterexample", sequences,
                Map.of(1, 2.0, 2, 3.0, 3, 1.0, 4, 3.0));
        MinerConfig config = new MinerConfig();
        config.constraints = new Constraints(0, 1, 2, 6);
        config.k = 12;
        config.maxPatternLength = 3;
        config.selector = MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH;
        RankingComparison.Scored scored = RankingComparison.mine(db, config);
        Pattern missed = new Pattern(4, 4, 3);
        assertEquals(51.333333333, round(scored.scoreOf(missed)), 1e-9);
        assertTrue(scored.ranking().contains(missed),
                "the search dropped [4 4 3] from the greedy top-12; ranking was " + scored.ranking());
    }

    private static double round(double v) {
        return Math.round(v * 1e9) / 1e9;
    }

    private static QDatabase randomDatabase(Random random, int alphabet) {
        List<QSequence> sequences = new ArrayList<>();
        int n = 3 + random.nextInt(4);
        for (int s = 0; s < n; s++) {
            int length = 8 + random.nextInt(14);
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int i = 0; i < length; i++) {
                items[i] = 1 + random.nextInt(alphabet);
                // Wide spread so that which occurrence a selector keeps matters.
                quantities[i] = 1 + random.nextInt(random.nextBoolean() ? 2 : 20);
            }
            sequences.add(new QSequence(s, items, quantities));
        }
        Map<Integer, Double> external = new HashMap<>();
        for (int item = 1; item <= alphabet; item++) {
            external.put(item, (double) (1 + random.nextInt(3)));
        }
        return new QDatabase("random", sequences, external);
    }

    private static List<Pattern> allPatterns(int alphabet, int maxLength) {
        List<Pattern> out = new ArrayList<>();
        List<int[]> frontier = new ArrayList<>();
        for (int item = 1; item <= alphabet; item++) {
            frontier.add(new int[] {item});
        }
        while (!frontier.isEmpty()) {
            List<int[]> next = new ArrayList<>();
            for (int[] p : frontier) {
                out.add(new Pattern(p));
                if (p.length < maxLength) {
                    for (int item = 1; item <= alphabet; item++) {
                        int[] q = java.util.Arrays.copyOf(p, p.length + 1);
                        q[p.length] = item;
                        next.add(q);
                    }
                }
            }
            frontier = next;
        }
        return out;
    }
}
