// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Pattern;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression test for a defect that stayed invisible for a long time: the heap
 * accepted the same pattern twice, once from threshold raising and once from the
 * main search, so each duplicate occupied two of the k slots and the reported
 * top-k held half as many distinct patterns as requested.
 *
 * <p>It survived because every comparison run had threshold raising enabled on
 * both sides, so both sides were wrong in the same way and their checksums
 * matched. It surfaced only when raising was first compared against no raising.
 * The lesson is in the test rather than in a comment: an ablation that never
 * turns a component off cannot detect a fault inside it.
 */
class TopKHeapTest {

    @Test
    void repeatedOffersDoNotConsumeExtraSlots() {
        TopKHeap heap = new TopKHeap(3);
        heap.offer(new Pattern(1, 2), 10.0);
        heap.offer(new Pattern(1, 2), 10.0);
        heap.offer(new Pattern(3, 4), 8.0);
        heap.offer(new Pattern(3, 4), 8.0);
        heap.offer(new Pattern(5, 6), 6.0);
        heap.offer(new Pattern(7, 8), 4.0);

        List<TopKHeap.Entry> top = heap.sortedDescending();
        assertEquals(3, top.size());
        assertEquals(distinctPatterns(top), top.size(), "the heap must not hold a pattern twice");
        assertEquals(new Pattern(1, 2), top.get(0).pattern());
        assertEquals(new Pattern(3, 4), top.get(1).pattern());
        assertEquals(new Pattern(5, 6), top.get(2).pattern());
        assertEquals(6.0, heap.threshold(), 1e-9);
    }

    @Test
    void evictedPatternsCanBeOfferedAgain() {
        TopKHeap heap = new TopKHeap(2);
        heap.offer(new Pattern(1), 1.0);
        heap.offer(new Pattern(2), 2.0);
        heap.offer(new Pattern(3), 3.0);
        // Pattern 1 was evicted; offering it again must be possible but must not
        // succeed, since its value is still below the threshold.
        heap.offer(new Pattern(1), 1.0);
        List<TopKHeap.Entry> top = heap.sortedDescending();
        assertEquals(2, top.size());
        assertEquals(distinctPatterns(top), top.size());
        assertTrue(top.stream().noneMatch(e -> e.pattern().equals(new Pattern(1))));
    }

    @Test
    void thresholdIsZeroUntilTheHeapIsFull() {
        TopKHeap heap = new TopKHeap(3);
        assertEquals(0.0, heap.threshold(), 1e-9);
        heap.offer(new Pattern(1), 5.0);
        heap.offer(new Pattern(1), 5.0);
        assertEquals(0.0, heap.threshold(), 1e-9,
                "a duplicate must not make the heap look full");
    }

    private static int distinctPatterns(List<TopKHeap.Entry> entries) {
        Set<Pattern> seen = new HashSet<>();
        for (TopKHeap.Entry e : entries) {
            seen.add(e.pattern());
        }
        return seen.size();
    }
}
