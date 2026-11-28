// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.TimingProtocol;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The protocol decides how many repetitions a table cell rests on and whether a
 * claimed difference is allowed to be published at all, so its boundaries are
 * worth pinning rather than trusting.
 */
class TimingProtocolTest {

    @Test
    void tierBoundariesFollowTheDesignTable() {
        assertEquals(15, TimingProtocol.repetitionsFor(0.0));
        assertEquals(15, TimingProtocol.repetitionsFor(0.999));
        assertEquals(10, TimingProtocol.repetitionsFor(1.0));
        assertEquals(10, TimingProtocol.repetitionsFor(10.0));
        assertEquals(5, TimingProtocol.repetitionsFor(10.001));
        assertEquals(5, TimingProtocol.repetitionsFor(120.0));
        assertEquals(3, TimingProtocol.repetitionsFor(120.001));
    }

    @Test
    void warmupRunsAreDiscardedAndRepetitionsAreMeasured() {
        AtomicInteger calls = new AtomicInteger();
        TimingProtocol protocol = new TimingProtocol(3, 7, false);
        TimingProtocol.Measured<String> measured =
                protocol.measure(() -> "constant-" + calls.incrementAndGet(), v -> "same");

        assertEquals(10, calls.get(), "three warm-up calls plus seven measured repetitions");
        assertEquals(7, measured.repetitions());
        assertEquals(7, measured.asRow("wall").get("wall_ms_each").toString().split(";").length,
                "every individual timing is recorded, not only the summary");
    }

    @Test
    void tierIsDerivedFromTheObservedDurationWhenNotOverridden() {
        // A sub-second action must land in the densest tier. Deriving the tier
        // from the measurement is the point: the flag it replaced was a number
        // the caller declared, and declaring it one tier too high bought the run
        // fewer repetitions than the protocol requires with nothing in the output
        // to show for it.
        TimingProtocol protocol = new TimingProtocol(1, 0, false);
        assertEquals(15, protocol.measure(() -> "x", v -> v).repetitions());
    }

    @Test
    void aRunWhoseResultChangesBetweenRepetitionsIsRefused() {
        AtomicInteger counter = new AtomicInteger();
        TimingProtocol protocol = new TimingProtocol(1, 4, false);
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> protocol.measure(counter::incrementAndGet, String::valueOf));
        assertTrue(failure.getMessage().contains("not "),
                () -> "the failure must say the run is not deterministic: " + failure.getMessage());
    }

    @Test
    void summaryStatisticsMatchHandComputedValues() {
        double[] millis = {10, 12, 14, 16, 18};
        TimingProtocol.Measured<String> m =
                TimingProtocol.Measured.ofExternalTimings("v", millis, 3);

        assertEquals(14.0, m.meanMillis(), 1e-9);
        // Sample standard deviation with n-1: sqrt(40/4) = sqrt(10).
        assertEquals(Math.sqrt(10.0), m.sdMillis(), 1e-9);
        assertEquals(14.0, m.medianMillis(), 1e-9);
        assertEquals(12.0, m.p25Millis(), 1e-9);
        assertEquals(16.0, m.p75Millis(), 1e-9);
        assertEquals(10.0, m.minMillis(), 1e-9);
        assertEquals(18.0, m.maxMillis(), 1e-9);
        assertFalse(m.skewed(), "a symmetric sample must be reported as mean±sd");
        assertEquals("14.0±3.2", m.cell());
    }

    @Test
    void aSkewedSampleIsReportedAsMedianWithQuartiles() {
        // One long tail: the mean sits well above the median, so mean±sd would
        // describe a distribution this sample does not have.
        double[] millis = {10, 10, 11, 11, 200};
        TimingProtocol.Measured<String> m =
                TimingProtocol.Measured.ofExternalTimings("v", millis, 3);
        assertTrue(m.skewed());
        assertEquals("11.0 [10.0–11.0]", m.cell());
    }

    @Test
    void aDifferenceSmallerThanTheNoiseIsNotSeparated() {
        TimingProtocol.Measured<String> a =
                TimingProtocol.Measured.ofExternalTimings("a", new double[]{100, 110, 90, 105, 95}, 3);
        TimingProtocol.Measured<String> b =
                TimingProtocol.Measured.ofExternalTimings("b", new double[]{102, 108, 92, 104, 99}, 3);
        assertFalse(a.separatedFrom(b),
                "two arms this close must not be publishable as different");

        TimingProtocol.Measured<String> slow =
                TimingProtocol.Measured.ofExternalTimings("c", new double[]{300, 310, 290, 305, 295}, 3);
        assertTrue(a.separatedFrom(slow), "a three-fold difference must be publishable");
    }

    @Test
    void everyReportedColumnIsPresentInTheRow() {
        Map<String, Object> row = TimingProtocol.Measured
                .ofExternalTimings("v", new double[]{1, 2, 3}, 3)
                .asRow("wall");
        for (String suffix : new String[]{"_repetitions", "_warmup_runs", "_mean_ms", "_sd_ms",
                "_median_ms", "_p25_ms", "_p75_ms", "_min_ms", "_max_ms", "_skewed", "_ms_each"}) {
            assertTrue(row.containsKey("wall" + suffix), () -> "missing column wall" + suffix);
        }
    }
}
