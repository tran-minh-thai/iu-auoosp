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
 * The incremental prefix bound skips exact occurrence selection for candidates
 * that cannot reach the top-k. It must leave the mined result untouched, and it
 * must never claim a value below the exact one.
 */
class PrefixWeightBoundTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength, int k) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 10), 4, 4, 20),
            new Setting(new Constraints(0, 2, 2, 10), 4, 5, 5),
            new Setting(new Constraints(0, 3, 2, 12), 5, 4, 10),
            // minSpan above the shorter pattern lengths: the exact value may not
            // replace the derived bound, so the recurrence has to keep degrading
            // gracefully instead of becoming unsafe.
            new Setting(new Constraints(0, 2, 5, 12), 4, 5, 20),
            new Setting(new Constraints(0, 0, 2, 8), 3, 5, 10));

    @Test
    void skippingLeavesTheResultUnchanged() {
        Random random = new Random(20260807L);
        long totalSkipped = 0;

        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 6; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet(), 8, 30);

                MinerConfig incremental = new MinerConfig();
                incremental.constraints = setting.constraints();
                incremental.k = setting.k();
                incremental.maxPatternLength = setting.maxLength();
                incremental.useIncrementalDp = true;
                incremental.verifyBoundSafety = true;

                MinerConfig plain = incremental.copy();
                plain.useIncrementalDp = false;

                Counters incrementalCounters = new Counters();
                String withBound = new IuooMiner(db, incremental, incrementalCounters, new PhaseTimer())
                        .mine().checksum();
                Counters plainCounters = new Counters();
                String withoutBound = new IuooMiner(db, plain, plainCounters, new PhaseTimer())
                        .mine().checksum();

                assertEquals(withoutBound, withBound,
                        "skipping an evaluation must not change the top-k set");
                assertEquals(0, incrementalCounters.boundSafetyViolations(),
                        "the prefix bound must never fall below the exact value");

                Map<String, Object> row = incrementalCounters.asRow();
                totalSkipped += (Long) row.get("skipped_exact_evaluation");
                assertTrue((Long) row.get("selector_calls")
                                <= (Long) plainCounters.asRow().get("selector_calls"),
                        "the incremental arm must never do more selector calls");
            }
        }
        assertTrue(totalSkipped > 0,
                "the sweep should exercise the skip path; if it never fires the test proves nothing");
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
