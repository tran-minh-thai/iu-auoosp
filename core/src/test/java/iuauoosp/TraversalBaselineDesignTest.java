// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.cli.RunTraversalBaseline;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The design of the traversal-baseline runner: which points each choice of axes
 * produces, and what the positions axis does to a database.
 *
 * <p>The positions axis exists because a prefix of the sequence list is the whole
 * database when there is one sequence. Each case below is chosen so that a
 * plausible mistake changes its answer: a point key that ignores the positions
 * fraction collapses the axis onto the reference point; rounding down instead of
 * up changes the length kept for 7 positions at one half.
 */
class TraversalBaselineDesignTest {

    private static final List<Integer> KS = List.of(10, 20, 50, 100);
    private static final List<Integer> SPANS = List.of(4, 6, 8, 10);
    private static final List<Double> FRACTIONS = List.of(0.2, 0.4, 0.6, 0.8, 1.0);

    private static List<String> keys(String axes) {
        return RunTraversalBaseline.designKeys(new LinkedHashSet<>(List.of(axes.split(","))),
                KS, SPANS, FRACTIONS, FRACTIONS, 20, 8);
    }

    @Test
    void theReferencePointIsSharedByEveryAxisItLiesOn() {
        assertEquals(11, keys("k,span-max,size").size());
        assertEquals(5, keys("positions").size());
        List<String> all = keys("k,span-max,size,positions");
        assertEquals(15, all.size());
        assertTrue(all.contains("20/8/1.0/1.0 k;span-max;size;positions"), all.toString());
    }

    @Test
    void thePositionsAxisVariesOnlyThePositionsFraction() {
        List<String> p = keys("positions");
        assertEquals(List.of("20/8/1.0/0.2 positions", "20/8/1.0/0.4 positions", "20/8/1.0/0.6 positions",
                "20/8/1.0/0.8 positions", "20/8/1.0/1.0 positions"), p);
    }

    @Test
    void truncationKeepsTheFirstPositionsRoundingUp() {
        QSequence seven = new QSequence(0, new int[] {1, 2, 3, 1, 2, 3, 1},
                new double[] {1, 2, 3, 4, 5, 6, 7});
        QSequence three = new QSequence(1, new int[] {3, 2, 1}, new double[] {9, 8, 7});
        QDatabase db = new QDatabase("t", List.of(seven, three), Map.of(1, 1.0, 2, 2.0, 3, 3.0));

        QDatabase half = RunTraversalBaseline.truncate(db, 0.5);
        assertEquals(2, half.size());
        assertArrayEquals(new int[] {1, 2, 3, 1}, half.sequences().get(0).itemsView());
        assertEquals(4.0, half.sequences().get(0).quantityAt(3));
        assertArrayEquals(new int[] {3, 2}, half.sequences().get(1).itemsView());
        assertEquals(1, half.sequences().get(1).sequenceId());

        QDatabase fifth = RunTraversalBaseline.truncate(db, 0.2);
        assertEquals(2, fifth.sequences().get(0).length());
        assertEquals(1, fifth.sequences().get(1).length());

        assertSame(db, RunTraversalBaseline.truncate(db, 1.0));
    }

    @Test
    void theSizeAxisCannotActOnADatabaseOfOneSequence() {
        Set<Integer> kept = new LinkedHashSet<>();
        for (double f : FRACTIONS) {
            kept.add(RunTraversalBaseline.sequencesKept(1, f));
        }
        assertEquals(Set.of(1), kept);
        Set<Integer> many = new LinkedHashSet<>();
        for (double f : FRACTIONS) {
            many.add(RunTraversalBaseline.sequencesKept(359, f));
        }
        assertEquals(5, many.size());
    }
}
