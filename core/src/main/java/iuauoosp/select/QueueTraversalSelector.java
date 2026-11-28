// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QSequence;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Left-to-right queue traversal: the occurrence order of HAOP-Miner's support
 * routine, extended with gap and span admission.
 *
 * <h2>The routine it follows</h2>
 *
 * <p>HAOP-Miner counts one-off occurrences with {@code common.no_que}
 * ({@code wuc567/Pattern-Mining/HAOP-Miner/Python/common.py}). It scans the
 * sequence once, left to right, and keeps one queue of positions per pattern
 * index. A position holding the item of pattern index {@code m} is appended to
 * queue {@code m} when that queue is shorter than queue {@code m-1}, trying the
 * deepest index first; otherwise, if it holds the first item, it opens a new
 * partial occurrence. The i-th entries of the queues form the i-th occurrence.
 * The routine never consults a utility, so which occurrences it returns is fixed
 * by position order alone.
 *
 * <p>Here the same rule is written with one FIFO of partial occurrences per
 * level. "Queue m is shorter than queue m-1" is exactly "some partial occurrence
 * is waiting at level m-1", and the entry it pairs with is the oldest such
 * partial, so a new position extends the head of the level below.
 *
 * <h2>The extension, and why it is canonical</h2>
 *
 * <p>{@code no_que} has no gap and no span constraint. Two additions make it
 * return only occurrences this miner accepts, and nothing else changes:
 * <ol>
 *   <li>a partial occurrence that no later position can extend — its last gap or
 *       its span is already too large — is dropped;</li>
 *   <li>a position is attached only if the gap to the partial's last position and,
 *       on completion, the span are admissible.</li>
 * </ol>
 * Partials reach each level in increasing order of both their first and their
 * last position, because only the head of a level ever advances. Hence the
 * expired partials of a level are always a prefix of its FIFO, dropping them from
 * the head removes all of them, and if the new head is not admissible for a
 * position then no partial of that level is. "Attach to the oldest partial that
 * can legally take this position" and "attach to the head after dropping the
 * expired prefix" are therefore the same rule, with no choice left open.
 *
 * <p>With the constraints unbounded nothing expires and every attachment is
 * admissible, so the traversal is {@code no_que} itself; the test suite checks
 * that against the upstream routine's output.
 *
 * <h2>What it is not</h2>
 *
 * <p>Not the optimum: the returned set is feasible, so its utility never exceeds
 * the exact selector's, and it is often lower once positions carry quantities.
 * Not the earliest-finish greedy either, which chooses among valid occurrences
 * only; this traversal is steered also by partial occurrences that never
 * complete. For a pattern of length one {@code no_que} returns the sequence length
 * whatever the sequence holds; this port returns the matching positions instead.
 */
public final class QueueTraversalSelector implements SequenceScanningSelector {

    private final Constraints constraints;

    public QueueTraversalSelector(Constraints constraints) {
        this.constraints = constraints;
    }

    @Override
    public String name() {
        return "queue-traversal";
    }

    @Override
    public boolean isExact() {
        return false;
    }

    @Override
    public SelectionResult select(QSequence sequence, Pattern pattern, int[] scanPositions,
                                  List<Occurrence> occurrences, boolean countCrossingPairs) {
        List<int[]> completed = traverse(sequence.itemsView(), scanPositions,
                pattern.itemsView(), constraints);
        List<Integer> selected = locate(completed, occurrences, pattern, sequence);
        double total = 0;
        for (int index : selected) {
            total += occurrences.get(index).utility();
        }
        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;
        return new SelectionResult(total, selected.size(), List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences), occurrences.size(), crossing, false);
    }

    /**
     * The traversal itself, on raw positions.
     *
     * @param items         item at every position of the sequence
     * @param scanPositions ascending positions to visit; must include every
     *                      position whose item occurs in {@code pattern}
     * @param pattern       pattern items
     * @return completed occurrences in completion order, i.e. by increasing end
     */
    public static List<int[]> traverse(int[] items, int[] scanPositions, int[] pattern,
                                       Constraints constraints) {
        int m = pattern.length;
        List<int[]> completed = new ArrayList<>();
        if (m == 0) {
            return completed;
        }
        @SuppressWarnings("unchecked")
        ArrayDeque<int[]>[] waiting = new ArrayDeque[Math.max(m - 1, 0)];
        for (int level = 0; level < waiting.length; level++) {
            waiting[level] = new ArrayDeque<>();
        }
        int previous = -1;
        for (int k : scanPositions) {
            if (k <= previous) {
                throw new IllegalArgumentException(
                        "scan positions must be strictly ascending; " + k + " follows " + previous);
            }
            previous = k;
            int item = items[k];
            boolean attached = false;
            for (int level = m - 1; level >= 1; level--) {
                if (pattern[level] != item) {
                    continue;
                }
                ArrayDeque<int[]> below = waiting[level - 1];
                while (!below.isEmpty() && expired(below.peekFirst(), k, constraints)) {
                    below.pollFirst();
                }
                if (below.isEmpty()) {
                    continue;
                }
                int[] head = below.peekFirst();
                if (!admissible(head, k, level == m - 1, constraints)) {
                    continue;
                }
                below.pollFirst();
                int[] extended = java.util.Arrays.copyOf(head, head.length + 1);
                extended[head.length] = k;
                if (level == m - 1) {
                    completed.add(extended);
                } else {
                    waiting[level].addLast(extended);
                }
                attached = true;
                break;
            }
            if (!attached && pattern[0] == item) {
                if (m == 1) {
                    if (constraints.spanOk(k, k)) {
                        completed.add(new int[] {k});
                    }
                } else {
                    waiting[0].addLast(new int[] {k});
                }
            }
        }
        return completed;
    }

    /** No position at or after {@code k} can extend this partial occurrence. */
    private static boolean expired(int[] partial, int k, Constraints c) {
        int last = partial[partial.length - 1];
        long gap = (long) k - last - 1;
        long span = (long) k - partial[0] + 1;
        return gap > c.gapMax() || span > c.spanMax();
    }

    private static boolean admissible(int[] partial, int k, boolean completes, Constraints c) {
        int last = partial[partial.length - 1];
        if (!c.gapOk(last, k)) {
            return false;
        }
        long span = (long) k - partial[0] + 1;
        return completes ? c.spanOk(partial[0], k) : span <= c.spanMax();
    }

    /**
     * Index of every completed occurrence in the enumerated list. Both are ordered
     * by end, and one-off occurrences never share an end, so one merge pass finds
     * them. A completed occurrence the enumerator did not list means the two
     * disagree about what an occurrence is; that is an error, not a skip.
     */
    private static List<Integer> locate(List<int[]> completed, List<Occurrence> occurrences,
                                        Pattern pattern, QSequence sequence) {
        List<Integer> indices = new ArrayList<>(completed.size());
        int cursor = 0;
        for (int[] tuple : completed) {
            int end = tuple[tuple.length - 1];
            while (cursor < occurrences.size() && occurrences.get(cursor).end() < end) {
                cursor++;
            }
            int found = -1;
            for (int j = cursor; j < occurrences.size() && occurrences.get(j).end() == end; j++) {
                if (java.util.Arrays.equals(occurrences.get(j).positions(), tuple)) {
                    found = j;
                    break;
                }
            }
            if (found < 0) {
                throw new IllegalStateException(
                        "The queue traversal completed " + java.util.Arrays.toString(tuple)
                                + " for pattern " + pattern + " in sequence " + sequence.sequenceId()
                                + ", but the enumerated list has no such occurrence. The traversal "
                                + "and the enumerator disagree about the constraints.");
            }
            indices.add(found);
        }
        return indices;
    }
}
