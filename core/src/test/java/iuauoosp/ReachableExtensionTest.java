// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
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
 * Extending only by items the carrier can reach must give exactly the result
 * that extending by the whole alphabet gives.
 *
 * <p>The argument is short — an unreachable item yields an empty carrier and the
 * subtree is discarded on the next line — but an argument is not a check, and
 * this optimisation is what makes a large alphabet tractable, so it is the last
 * place to rely on reasoning alone.
 */
class ReachableExtensionTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 8), 4, 4),
            new Setting(new Constraints(0, 3, 2, 10), 12, 3),
            new Setting(new Constraints(1, 4, 5, 12), 8, 3),
            new Setting(new Constraints(0, 0, 2, 6), 6, 4));

    @Test
    void restrictingExtensionsPreservesTheResult() {
        Random random = new Random(20260807L);
        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 5; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet());

                MinerConfig restricted = new MinerConfig();
                restricted.constraints = setting.constraints();
                restricted.k = 15;
                restricted.maxPatternLength = setting.maxLength();
                restricted.restrictExtensionsToReachable = true;

                MinerConfig full = restricted.copy();
                full.restrictExtensionsToReachable = false;

                Counters restrictedCounters = new Counters();
                String withRestriction = new IuooMiner(db, restricted, restrictedCounters,
                        new PhaseTimer()).mine().checksum();
                Counters fullCounters = new Counters();
                String withoutRestriction = new IuooMiner(db, full, fullCounters,
                        new PhaseTimer()).mine().checksum();

                assertEquals(withoutRestriction, withRestriction,
                        "restricting extensions to reachable items must not change the top-k set");
                assertTrue((Long) restrictedCounters.asRow().get("nodes_visited")
                                <= (Long) fullCounters.asRow().get("nodes_visited"),
                        "the restricted arm must never visit more nodes");
            }
        }
    }

    private static QDatabase randomDatabase(Random random, int alphabet) {
        Map<Integer, Double> external = new HashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0 + random.nextInt(9));
        }
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int length = 12 + random.nextInt(12);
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
}
