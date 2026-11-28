// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Machine-dependent measurements: wall-clock time, CPU time and peak memory,
 * broken down by phase.
 *
 * <p>Wall time and CPU time are collected side by side. A large divergence
 * between them means the host was noisy and the measurement is unusable, so the
 * ratio is written into every result row rather than being checked once by hand.
 *
 * <p>Phases follow {@code fig_phase_breakdown}: preprocessing, candidate
 * generation, bound evaluation, occurrence selection, top-k maintenance.
 * Preprocessing is reported separately and still counted in the total when
 * comparing against baselines.
 */
public final class PhaseTimer {

    public enum Phase {
        PREPROCESSING,
        CANDIDATE_GENERATION,
        BOUND_EVALUATION,
        OCCURRENCE_SELECTION,
        TOPK_MAINTENANCE
    }

    private final Map<Phase, Long> wallNanos = new LinkedHashMap<>();
    private final Map<Phase, Long> cpuNanos = new LinkedHashMap<>();
    private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    private final java.util.ArrayDeque<Phase> stack = new java.util.ArrayDeque<>();
    private long lastWall;
    private long lastCpu;
    private long peakHeapBytes;

    public PhaseTimer() {
        for (Phase p : Phase.values()) {
            wallNanos.put(p, 0L);
            cpuNanos.put(p, 0L);
        }
    }

    /**
     * Opens a phase and returns its scope; scopes must close in reverse order,
     * which try-with-resources guarantees.
     *
     * <h2>Exclusive, because inclusive was wrong</h2>
     * Each scope used to record its own elapsed time on close, independently of
     * any scope enclosing it. Phases nest — {@code ThresholdRaiser} runs inside
     * {@code TOPK_MAINTENANCE} and calls {@code evaluate}, which opens
     * {@code CANDIDATE_GENERATION} — so the same nanoseconds were added to both,
     * the reported total exceeded the time actually spent, and every share was
     * distorted by an amount nobody could see. an earlier first table was read under
     * that defect.
     *
     * <p>Time is now attributed to the phase on <b>top of the stack</b> at the
     * moment it elapses, so each phase gets its own time and nothing is counted
     * twice. The columns therefore mean <em>self</em> time, and their sum is the
     * time spent inside any phase at all — still not the whole run, because
     * regions outside every scope remain unattributed, which the runners cross-check
     * against the measured wall clock.
     */
    public Scope enter(Phase phase) {
        long wall = System.nanoTime();
        long cpu = threads.getCurrentThreadCpuTime();
        if (!stack.isEmpty()) {
            accrue(stack.peek(), wall - lastWall, cpu - lastCpu);
        }
        stack.push(phase);
        lastWall = wall;
        lastCpu = cpu;
        return new Scope();
    }

    private void accrue(Phase phase, long wall, long cpu) {
        wallNanos.merge(phase, wall, Long::sum);
        cpuNanos.merge(phase, cpu, Long::sum);
    }

    /**
     * Samples heap usage. The sampling interval is a declared protocol row, so
     * callers must drive this from one place rather than sprinkling calls.
     */
    public void sampleMemory() {
        Runtime rt = Runtime.getRuntime();
        peakHeapBytes = Math.max(peakHeapBytes, rt.totalMemory() - rt.freeMemory());
    }

    /** Wall nanoseconds accrued to all phases so far; for measuring unattributed time. */
    public long totalWallNanos() {
        long total = 0;
        for (long value : wallNanos.values()) {
            total += value;
        }
        return total;
    }

    public Map<String, Object> asRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        long totalWall = 0;
        long totalCpu = 0;
        for (Phase p : Phase.values()) {
            long w = wallNanos.get(p);
            long c = cpuNanos.get(p);
            totalWall += w;
            totalCpu += c;
            row.put("wall_ms_" + p.name().toLowerCase(), w / 1e6);
            row.put("cpu_ms_" + p.name().toLowerCase(), c / 1e6);
        }
        row.put("wall_ms_total", totalWall / 1e6);
        row.put("cpu_ms_total", totalCpu / 1e6);
        row.put("cpu_to_wall_ratio", totalWall == 0 ? 0.0 : (double) totalCpu / totalWall);
        row.put("peak_heap_bytes", peakHeapBytes);
        return row;
    }

    public final class Scope implements AutoCloseable {

        private Scope() {
        }

        @Override
        public void close() {
            if (stack.isEmpty()) {
                throw new IllegalStateException(
                        "a phase scope closed while none was open; scopes must nest, and a "
                                + "mismatched close would silently misattribute every later "
                                + "measurement");
            }
            long wall = System.nanoTime();
            long cpu = threads.getCurrentThreadCpuTime();
            accrue(stack.pop(), wall - lastWall, cpu - lastCpu);
            lastWall = wall;
            lastCpu = cpu;
        }
    }
}
