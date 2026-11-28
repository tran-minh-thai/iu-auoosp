// SPDX-License-Identifier: MIT
package iuauoosp.miner;

import iuauoosp.model.Pattern;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Min-heap of size k holding the current best patterns. The dynamic pruning
 * threshold is the smallest average utility inside the heap once it is full,
 * and zero before that.
 *
 * <p>Ties are broken by pattern order so that the reported top-k set is
 * deterministic. Without a deterministic tie-break the result checksum used by
 * the ablation assertion would fluctuate between runs and could not certify
 * that a flag preserved the output.
 */
public final class TopKHeap {

    public record Entry(Pattern pattern, double averageUtility) {
    }

    private static final Comparator<Entry> ORDER =
            Comparator.comparingDouble(Entry::averageUtility)
                    .thenComparing(Entry::pattern, Comparator.reverseOrder());

    private final int k;
    private final PriorityQueue<Entry> heap = new PriorityQueue<>(ORDER);
    /**
     * Patterns currently in the heap. A pattern can be offered more than once —
     * threshold raising scores it, then the main search reaches it again — and
     * average utility is a deterministic function of the pattern, so the repeat
     * carries no new information. Without this set the duplicates occupy two
     * slots each and the reported top-k silently contains half as many distinct
     * patterns as asked for.
     */
    private final java.util.Set<Pattern> members = new java.util.HashSet<>();

    public TopKHeap(int k) {
        this.k = k;
    }

    public void offer(Pattern pattern, double averageUtility) {
        if (members.contains(pattern)) {
            return;
        }
        Entry candidate = new Entry(pattern, averageUtility);
        if (heap.size() < k) {
            heap.add(candidate);
            members.add(pattern);
            return;
        }
        Entry worst = heap.peek();
        if (ORDER.compare(candidate, worst) > 0) {
            heap.poll();
            members.remove(worst.pattern());
            heap.add(candidate);
            members.add(pattern);
        }
    }

    /**
     * Current dynamic threshold; candidates bounded below it cannot enter.
     *
     * <p>Before the heap is full the paper's threshold is minus infinity. Returning
     * 0.0 is equivalent only because external utilities and quantities are strictly
     * positive, so no bound and no average utility is negative; {@link
     * iuauoosp.model.QDatabase} and {@link iuauoosp.model.QSequence} enforce that.
     */
    public double threshold() {
        return heap.size() < k ? 0.0 : heap.peek().averageUtility();
    }

    public List<Entry> sortedDescending() {
        List<Entry> out = new ArrayList<>(heap);
        out.sort(ORDER.reversed());
        return out;
    }

    /**
     * Checksum of the result set, used to assert that a result-preserving flag
     * really preserved the result. Utilities are rounded before hashing so that
     * a different but mathematically equivalent summation order does not raise
     * a false alarm.
     */
    public String checksum() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : sortedDescending()) {
            sb.append(e.pattern()).append('=')
              .append(String.format("%.9f", e.averageUtility())).append(';');
        }
        return Integer.toHexString(sb.toString().hashCode()) + ":" + sb.length();
    }
}
