// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * With fewer than k eligible patterns the result holds exactly those patterns.
 * Seeding the heap with single items that have no occurrence (span minimum 2)
 * used to pad it with zero-valued entries. Database: the single sequence "a b",
 * span exactly 2, maximum length 2, k = 2; the only eligible pattern is "a b".
 */
class ThresholdRaiserZeroValueTest {

    @Test
    void zeroValuedSeedsAreNotReturned() {
        QDatabase db = new QDatabase("ab",
                List.of(new QSequence(0, new int[] {1, 2}, new double[] {3, 4})),
                Map.of(1, 2.0, 2, 5.0));
        for (boolean raising : new boolean[] {false, true}) {
            MinerConfig config = new MinerConfig();
            config.constraints = new Constraints(0, 0, 2, 2);
            config.k = 2;
            config.maxPatternLength = 2;
            config.useThresholdRaising = raising;
            List<TopKHeap.Entry> result =
                    new IuooMiner(db, config, new Counters(), new PhaseTimer()).mine().sortedDescending();
            assertEquals(1, result.size(), "raising=" + raising + ", got " + result);
            assertEquals(new Pattern(1, 2), result.get(0).pattern());
        }
    }
}
