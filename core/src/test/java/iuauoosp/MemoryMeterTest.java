// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.MemoryMeter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The memory interval contains an allocation of known size.
 *
 * <p>A meter that has never seen a known allocation has never shown it can see
 * one. The call below keeps 64 MB alive until it returns; the lower bound must
 * rise by at least that much over the heap before the call, and the upper bound
 * must not fall below the lower one.
 */
class MemoryMeterTest {

    private static final int SIZE = 64 * 1024 * 1024;

    @Test
    void aKnownAllocationLandsInsideTheInterval() {
        MemoryMeter.Measured<byte[]> m = new MemoryMeter(1000).measure(() -> {
            byte[] block = new byte[SIZE];
            block[SIZE - 1] = 1;
            return block;
        });
        MemoryMeter.Reading r = m.reading();
        assertEquals(SIZE, m.value().length);
        assertTrue(r.peakSampledBytes() - r.heapBeforeBytes() >= 0.95 * SIZE,
                "lower bound rose by only " + (r.peakSampledBytes() - r.heapBeforeBytes())
                        + " bytes for a " + SIZE + "-byte allocation");
        assertTrue(r.peakPoolSumBytes() >= r.peakSampledBytes(),
                "upper bound " + r.peakPoolSumBytes() + " below lower bound " + r.peakSampledBytes());
        assertTrue(r.bracketHolds());
        assertTrue(r.samples() >= 1);
    }

    @Test
    void aNonPositiveSampleIntervalIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new MemoryMeter(0));
    }
}
