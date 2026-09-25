package iuauoosp;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QSequence;
import iuauoosp.select.QueueTraversalSelector;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The queue traversal against HAOP-Miner's own routine, and its gap and span
 * extension against hand-checked cases.
 *
 * <p>The reference is not this port and not a model of it: the expected outputs
 * were produced by the upstream {@code no_que} routine (the verbatim copy kept in
 * {@code results-probe/dev-machine-2026-08/haop-comparison/rf_probe.py}) and
 * written to a fixture by {@code tools/make_queue_traversal_fixture.py}.
 */
class QueueTraversalSelectorTest {

    private record Instance(int id, int[] items, int[] pattern, int count, List<int[]> occurrences) {
    }

    private static List<Instance> fixture() throws Exception {
        List<Instance> out = new ArrayList<>();
        try (InputStream in = QueueTraversalSelectorTest.class.getResourceAsStream(
                "/queue_traversal_no_que.tsv")) {
            assertTrue(in != null, "fixture queue_traversal_no_que.tsv is missing from test resources");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                List<int[]> occurrences = new ArrayList<>();
                if (!f[4].isEmpty()) {
                    for (String tuple : f[4].split(";")) {
                        occurrences.add(Arrays.stream(tuple.split(",")).mapToInt(Integer::parseInt).toArray());
                    }
                }
                out.add(new Instance(Integer.parseInt(f[0]), letters(f[1]), letters(f[2]),
                        Integer.parseInt(f[3]), occurrences));
            }
        }
        return out;
    }

    private static int[] letters(String s) {
        return s.chars().map(c -> c - 'A' + 1).toArray();
    }

    private static int[] everyPosition(int[] items) {
        return IntStream.range(0, items.length).toArray();
    }

    private static int[] patternPositions(int[] items, int[] pattern) {
        return IntStream.range(0, items.length)
                .filter(k -> Arrays.stream(pattern).anyMatch(p -> p == items[k])).toArray();
    }

    @Test
    void reproducesTheUpstreamRoutineWhenUnconstrained() throws Exception {
        List<Instance> instances = fixture();
        int withOccurrence = 0;
        for (Instance in : instances) {
            List<int[]> got = QueueTraversalSelector.traverse(
                    in.items(), everyPosition(in.items()), in.pattern(), Constraints.unconstrained());
            assertEquals(in.count(), got.size(), "count differs on fixture instance " + in.id());
            for (int i = 0; i < got.size(); i++) {
                assertTrue(Arrays.equals(in.occurrences().get(i), got.get(i)),
                        "occurrence " + i + " differs on fixture instance " + in.id() + ": upstream "
                                + Arrays.toString(in.occurrences().get(i)) + ", port "
                                + Arrays.toString(got.get(i)));
            }
            withOccurrence += got.isEmpty() ? 0 : 1;
        }
        // Denominators, so a fixture that lost its content cannot pass as agreement.
        assertEquals(3000, instances.size(), "fixture size");
        assertTrue(withOccurrence >= 1000, "only " + withOccurrence + " instances had an occurrence");
    }

    @Test
    void visitingOnlyPatternItemPositionsChangesNothing() throws Exception {
        int compared = 0;
        for (Instance in : fixture()) {
            for (Constraints c : List.of(Constraints.unconstrained(), new Constraints(0, 2, 2, 8),
                    new Constraints(1, 3, 3, 6), new Constraints(0, 0, 1, 4))) {
                List<int[]> all = QueueTraversalSelector.traverse(in.items(), everyPosition(in.items()),
                        in.pattern(), c);
                List<int[]> some = QueueTraversalSelector.traverse(in.items(),
                        patternPositions(in.items(), in.pattern()), in.pattern(), c);
                assertEquals(render(all), render(some), "instance " + in.id() + " under " + c);
                compared++;
            }
        }
        assertEquals(12000, compared);
    }

    @Test
    void aPartialPastTheGapLimitExpires() {
        // A . . . B with gap at most 2: the A cannot reach the B.
        int[] items = {1, 9, 9, 9, 2};
        int[] ab = {1, 2};
        assertEquals(0, QueueTraversalSelector.traverse(items, everyPosition(items), ab,
                new Constraints(0, 2, 1, 100)).size());
        assertEquals(1, QueueTraversalSelector.traverse(items, everyPosition(items), ab,
                new Constraints(0, 3, 1, 100)).size());
    }

    @Test
    void aPartialPastTheSpanLimitExpires() {
        // A B . . C: every gap is legal but the span is 5.
        int[] items = {1, 2, 9, 9, 3};
        int[] abc = {1, 2, 3};
        assertEquals(0, QueueTraversalSelector.traverse(items, everyPosition(items), abc,
                new Constraints(0, 2, 1, 4)).size());
        assertEquals(1, QueueTraversalSelector.traverse(items, everyPosition(items), abc,
                new Constraints(0, 2, 1, 5)).size());
    }

    @Test
    void theSpanLowerBoundIsCheckedOnlyOnCompletion() {
        int[] ab = {1, 2};
        int[] adjacent = {1, 2};
        int[] apart = {1, 9, 2};
        Constraints atLeastThree = new Constraints(0, 2, 3, 8);
        assertEquals(0, QueueTraversalSelector.traverse(adjacent, everyPosition(adjacent), ab,
                atLeastThree).size());
        assertEquals(1, QueueTraversalSelector.traverse(apart, everyPosition(apart), ab,
                atLeastThree).size());
    }

    @Test
    void theOldestWaitingPartialIsExtendedFirst() {
        // A A B with gap in [0,2]: the B pairs with the first A, as upstream pairs
        // the i-th entries of the queues.
        int[] items = {1, 1, 2};
        List<int[]> got = QueueTraversalSelector.traverse(items, everyPosition(items), new int[] {1, 2},
                new Constraints(0, 2, 1, 8));
        assertEquals("[0,2]", render(got));
    }

    @Test
    void aTooSmallGapBlocksTheWholeLevel() {
        // Gap at least 1: A B has gap 0, so nothing completes, and no later A is
        // tried instead -- the head has the largest gap of its level.
        int[] items = {1, 2};
        assertEquals(0, QueueTraversalSelector.traverse(items, everyPosition(items), new int[] {1, 2},
                new Constraints(1, 2, 1, 8)).size());
    }

    @Test
    void aCompletedOccurrenceMissingFromTheListIsAnError() {
        QSequence s = new QSequence(0, new int[] {1, 2}, new double[] {1, 1});
        QueueTraversalSelector selector = new QueueTraversalSelector(new Constraints(0, 2, 1, 8));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> selector.select(
                s, new Pattern(1, 2), new int[] {0, 1}, List.<Occurrence>of(), false));
        assertTrue(e.getMessage().contains("no such occurrence"), e.getMessage());
    }

    private static String render(List<int[]> tuples) {
        List<String> parts = new ArrayList<>();
        for (int[] t : tuples) {
            parts.add(Arrays.toString(t).replace(" ", ""));
        }
        return String.join(";", parts);
    }
}
