// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * Peak heap of one call, reported as an interval that contains the true peak.
 *
 * <h2>Why an interval</h2>
 *
 * <p>No single reading of a Java heap gives its peak. Sampling the used heap at a
 * fixed interval misses whatever happens between samples, so its maximum is a
 * <b>lower</b> bound. Each heap pool records its own peak exactly, but the pools
 * peak at different moments, and the peak of a sum is at most the sum of the
 * peaks, so the sum of pool peaks is an <b>upper</b> bound:
 * <pre>
 *   max over samples of used(t)  &lt;=  max over t of sum_p used_p(t)  &lt;=  sum_p max over t of used_p(t)
 * </pre>
 * Reporting both keeps the claim true whatever the collector did. A wide interval
 * says the collector moved memory between pools during the call; it is not noise
 * to be averaged away.
 *
 * <p>Both ends read the SAME quantity, the used size of the heap pools. The first
 * version sampled {@code Runtime.totalMemory() - freeMemory()} instead, which the
 * collector accounts differently from the pools, and its "lower" bound came out
 * above the "upper" one (75,271,944 against 75,144,248 bytes, found by
 * {@code MemoryMeterTest}). The inequality above holds only within one quantity.
 *
 * <h2>What the numbers include</h2>
 *
 * <p>Used heap, garbage included, as the conventional peak-memory figure of
 * pattern-mining papers is. Everything already live when the call starts — the
 * loaded database, the JVM's own objects — is in it too; it is reported
 * separately as {@code heap_before_bytes} after a collection, so the part the call
 * added can be read off. The figure depends on the maximum heap size the JVM was
 * started with, which is recorded in the run metadata.
 *
 * <h2>Kept apart from timing</h2>
 *
 * <p>The sampling thread and the collection before the call would perturb a
 * timing, so a runner measures memory in a call of its own, never inside a timed
 * repetition.
 */
public final class MemoryMeter {

    /** One call's reading. Every field is in bytes except the counts. */
    public record Reading(long heapBeforeBytes, long peakSampledBytes, long peakPoolSumBytes,
                          long samples, long sampleIntervalMicros, boolean bracketHolds) {

        public Map<String, Object> asRow(String prefix) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(prefix + "_heap_before_bytes", heapBeforeBytes);
            row.put(prefix + "_peak_heap_lower_bytes", peakSampledBytes);
            row.put(prefix + "_peak_heap_upper_bytes", peakPoolSumBytes);
            row.put(prefix + "_samples", samples);
            row.put(prefix + "_sample_interval_us", sampleIntervalMicros);
            row.put(prefix + "_bracket_holds", bracketHolds);
            return row;
        }
    }

    /** A value together with the memory reading of the call that produced it. */
    public record Measured<T>(T value, Reading reading) {
    }

    private final long sampleIntervalMicros;

    public MemoryMeter(long sampleIntervalMicros) {
        if (sampleIntervalMicros <= 0) {
            throw new IllegalArgumentException("sample interval must be positive, got "
                    + sampleIntervalMicros + " us");
        }
        this.sampleIntervalMicros = sampleIntervalMicros;
    }

    public <T> Measured<T> measure(Supplier<T> action) {
        List<MemoryPoolMXBean> heapPools = new ArrayList<>();
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP && pool.isValid()) {
                heapPools.add(pool);
            }
        }
        if (heapPools.isEmpty()) {
            throw new IllegalStateException("This JVM exposes no heap memory pool, so the "
                    + "peak cannot be bracketed. No memory figure is reported.");
        }
        System.gc();
        System.gc();
        long before = usedNow(heapPools);
        for (MemoryPoolMXBean pool : heapPools) {
            pool.resetPeakUsage();
        }

        AtomicLong peak = new AtomicLong(before);
        AtomicLong samples = new AtomicLong();
        AtomicBoolean running = new AtomicBoolean(true);
        Thread sampler = new Thread(() -> {
            long intervalNanos = sampleIntervalMicros * 1000L;
            while (running.get()) {
                peak.accumulateAndGet(usedNow(heapPools), Math::max);
                samples.incrementAndGet();
                LockSupport.parkNanos(intervalNanos);
            }
        }, "memory-meter-sampler");
        sampler.setDaemon(true);
        sampler.start();

        T value;
        try {
            value = action.get();
        } finally {
            running.set(false);
            try {
                sampler.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // One last sample after the call, so a call shorter than the interval still
        // contributes a reading taken while its result is alive.
        peak.accumulateAndGet(usedNow(heapPools), Math::max);
        samples.incrementAndGet();

        long poolSum = 0;
        for (MemoryPoolMXBean pool : heapPools) {
            MemoryUsage usage = pool.getPeakUsage();
            if (usage != null) {
                poolSum += usage.getUsed();
            }
        }
        long lower = peak.get();
        return new Measured<>(value, new Reading(before, lower, poolSum, samples.get(),
                sampleIntervalMicros, lower <= poolSum));
    }

    /** Used size of the heap pools right now: the quantity both bounds are taken of. */
    private static long usedNow(List<MemoryPoolMXBean> heapPools) {
        long used = 0;
        for (MemoryPoolMXBean pool : heapPools) {
            MemoryUsage usage = pool.getUsage();
            if (usage != null) {
                used += usage.getUsed();
            }
        }
        return used;
    }
}
