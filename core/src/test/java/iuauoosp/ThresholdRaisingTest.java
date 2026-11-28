// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.LevelTwoSeeds;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Threshold raising starts the dynamic threshold high by scoring short patterns
 * first. It must leave the mined result untouched and must never do more work
 * than the plain search on the invariant counters.
 */
class ThresholdRaisingTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength, int k) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 10), 4, 4, 20),
            new Setting(new Constraints(0, 2, 2, 10), 6, 5, 20),
            new Setting(new Constraints(0, 3, 2, 12), 8, 4, 10),
            new Setting(new Constraints(0, 2, 2, 10), 4, 5, 5),
            // No length-two occurrence can exist here, so the raiser must find
            // nothing to score rather than seeding something meaningless.
            new Setting(new Constraints(0, 2, 5, 12), 4, 5, 20));

    @Test
    void raisingLeavesTheResultUnchanged() {
        Random random = new Random(20260807L);
        long totalPairsScored = 0;

        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 6; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet(), 8, 40);

                MinerConfig raising = new MinerConfig();
                raising.constraints = setting.constraints();
                raising.k = setting.k();
                raising.maxPatternLength = setting.maxLength();
                raising.useThresholdRaising = true;
                raising.verifyBoundSafety = true;

                MinerConfig plain = raising.copy();
                plain.useThresholdRaising = false;

                Counters raisedCounters = new Counters();
                String withRaising = new IuooMiner(db, raising, raisedCounters, new PhaseTimer())
                        .mine().checksum();
                Counters plainCounters = new Counters();
                String withoutRaising = new IuooMiner(db, plain, plainCounters, new PhaseTimer())
                        .mine().checksum();

                assertEquals(withoutRaising, withRaising,
                        "threshold raising must not change the top-k set");
                assertEquals(0, raisedCounters.boundSafetyViolations());

                Map<String, Object> row = raisedCounters.asRow();
                totalPairsScored += (Long) row.get("raising_pairs_evaluated");
                assertEquals(0L, (Long) row.get("raising_pairs_skipped_by_cap"),
                        "these databases should not hit the pair cap; if they do the "
                                + "measurement covers less than it appears to");
            }
        }
        assertTrue(totalPairsScored > 0, "the sweep should actually score some pairs");
    }

    /**
     * Candidate pairs come from the data, not from the Cartesian product of the
     * alphabet, and only pairs that can actually occur are proposed.
     */
    @Test
    void discoveryProposesOnlyPairsThatCanOccur() {
        Constraints constraints = new Constraints(0, 1, 2, 3);
        QDatabase db = new QDatabase("t",
                List.of(new QSequence(0, new int[]{1, 2, 3}, new double[]{1, 1, 1})),
                Map.of(1, 1.0, 2, 1.0, 3, 1.0, 4, 1.0));

        List<LevelTwoSeeds.ScoredPair> pairs = LevelTwoSeeds.discover(db, constraints);
        List<String> names = new ArrayList<>();
        for (LevelTwoSeeds.ScoredPair pair : pairs) {
            names.add(pair.pattern().toString());
        }
        // Item 4 never appears, so no pair may mention it.
        assertTrue(names.stream().noneMatch(n -> n.contains("4")), names.toString());
        assertTrue(names.contains("1 2"));
        assertTrue(names.contains("2 3"));
        assertTrue(names.contains("1 3"));
        assertEquals(3, names.size());

        for (int i = 1; i < pairs.size(); i++) {
            assertTrue(pairs.get(i - 1).upperBound() >= pairs.get(i).upperBound(),
                    "pairs must arrive in decreasing bound order for the early exit to be sound");
        }
    }

    @Test
    void discoveryFindsNothingWhenNoPairCanSatisfySpan() {
        // gapMax 2 caps the distance at three, minSpan 5 demands at least five.
        Constraints constraints = new Constraints(0, 2, 5, 12);
        QDatabase db = new QDatabase("t",
                List.of(new QSequence(0, new int[]{1, 2, 1, 2, 1, 2}, new double[]{1, 2, 3, 4, 5, 6})),
                Map.of(1, 1.0, 2, 1.0));
        assertTrue(LevelTwoSeeds.discover(db, constraints).isEmpty());
    }

    private static QDatabase randomDatabase(Random random, int alphabet, int sequenceCount, int length) {
        Map<Integer, Double> external = new HashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0 + random.nextInt(9));
        }
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < sequenceCount; i++) {
            int len = length + random.nextInt(length);
            int[] items = new int[len];
            double[] quantities = new double[len];
            for (int k = 0; k < len; k++) {
                items[k] = 1 + random.nextInt(alphabet);
                quantities[k] = 1 + random.nextInt(9);
            }
            sequences.add(new QSequence(i, items, quantities));
        }
        return new QDatabase("random", sequences, external);
    }
}
