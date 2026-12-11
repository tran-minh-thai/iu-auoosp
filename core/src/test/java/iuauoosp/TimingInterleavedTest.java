// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.TimingProtocol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The interleaved schedule exists to remove one measured bias: the action measured first
 * in a process runs slower than identical code measured later. The last test reproduces
 * that bias with a synthetic cost that falls with the number of calls the process has
 * made, and shows the sequential schedule exposes it while the interleaved one does not.
 */
class TimingInterleavedTest {

    @Test
    void everyActionHoldsEveryPositionEquallyOftenWhenRoundsAreAMultiple() {
        List<String> calls = new ArrayList<>();
        List<Supplier<String>> actions = List.of(
                () -> { calls.add("a"); return "a"; },
                () -> { calls.add("b"); return "b"; },
                () -> { calls.add("c"); return "c"; });
        List<List<Integer>> positions = new ArrayList<>();
        List<TimingProtocol.Measured<String>> out =
                new TimingProtocol(2, 6, false).measureInterleaved(actions, v -> v, 0, positions);

        assertEquals(3 * (2 + 6), calls.size(), "two warm-up rounds plus six rounds, three actions each");
        for (int i = 0; i < 3; i++) {
            assertEquals(6, out.get(i).repetitions());
            for (int p = 1; p <= 3; p++) {
                final int pp = p;
                assertEquals(2, positions.get(i).stream().filter(x -> x == pp).count(),
                        "action " + i + " position " + p);
            }
        }
        // Rotation: the first call of consecutive rounds moves along by one action.
        assertEquals(List.of("a", "b", "c", "b", "c", "a"), calls.subList(0, 6));
    }

    @Test
    void repetitionsTakeTheLargestTierOfTheActions() {
        List<Supplier<Integer>> actions = List.of(() -> 1, () -> 2);
        List<TimingProtocol.Measured<Integer>> out =
                new TimingProtocol(1, 0, false).measureInterleaved(actions, String::valueOf, 0, null);
        assertEquals(15, out.get(0).repetitions());
        assertEquals(15, out.get(1).repetitions());
    }

    @Test
    void anActionOverItsBudgetLeavesTheRotationAndIsMarked() {
        AtomicInteger fastCalls = new AtomicInteger();
        List<Supplier<String>> actions = List.of(
                () -> { spin(30); return "slow"; },
                () -> { fastCalls.incrementAndGet(); return "fast"; });
        List<TimingProtocol.Measured<String>> out =
                new TimingProtocol(2, 4, false).measureInterleaved(actions, v -> v, 10, null);
        assertTrue(out.get(0).overTime());
        assertEquals(1, out.get(0).repetitions(), "only the first warm-up, a lower bound");
        assertFalse(out.get(1).overTime());
        assertEquals(4, out.get(1).repetitions());
        assertEquals(6, fastCalls.get());
    }

    @Test
    void aResultThatChangesBetweenRepetitionsStopsTheRun() {
        AtomicInteger n = new AtomicInteger();
        List<Supplier<Integer>> actions = List.of(() -> 1, n::incrementAndGet);
        assertThrows(IllegalStateException.class, () ->
                new TimingProtocol(1, 3, false).measureInterleaved(actions, String::valueOf, 0, null));
    }

    @Test
    void interleavingRemovesTheFirstMeasuredPenaltyThatTheSequentialScheduleShows() {
        // Cost of a call: 2 ms, plus 2 ms that decays with the number of calls the
        // "process" has made. Two identical actions.
        for (int trial = 0; trial < 2; trial++) {
            boolean interleave = trial == 1;
            AtomicInteger processCalls = new AtomicInteger();
            Supplier<String> body = () -> {
                int c = processCalls.getAndIncrement();
                spinMicros(2000 + (long) (2000 * Math.exp(-c / 12.0)));
                return "x";
            };
            List<Supplier<String>> actions = List.of(body, body);
            TimingProtocol protocol = new TimingProtocol(3, 12, false);
            double first;
            double second;
            if (interleave) {
                List<TimingProtocol.Measured<String>> out =
                        protocol.measureInterleaved(actions, v -> v, 0, null);
                first = out.get(0).meanMillis();
                second = out.get(1).meanMillis();
            } else {
                first = protocol.measure(actions.get(0), v -> v).meanMillis();
                second = protocol.measure(actions.get(1), v -> v).meanMillis();
            }
            double ratio = first / second;
            if (interleave) {
                assertTrue(Math.abs(ratio - 1) < 0.04, "interleaved ratio " + ratio);
            } else {
                assertTrue(ratio > 1.05, "sequential ratio " + ratio + " should show the penalty");
            }
        }
    }

    private static void spin(long millis) {
        spinMicros(millis * 1000);
    }

    private static void spinMicros(long micros) {
        long end = System.nanoTime() + micros * 1000;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }
}
