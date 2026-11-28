// SPDX-License-Identifier: MIT
package iuauoosp.occurrence;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.List;

/**
 * A pattern's carrier, held sparsely: only the sequences that actually contain a
 * tuple appear.
 *
 * <p>The first design kept one entry per sequence of the database. That is
 * natural on the datasets of the non-overlapping line, where a database is one
 * long sequence or a few hundred short ones, and it is unusable on a real
 * sequence database: with sixteen thousand items over two hundred thousand
 * sequences, building the length-one carriers alone means iterating every
 * sequence for every item, roughly four billion steps to discover that almost
 * every pair is empty.
 *
 * <p>Sparsity is not an optimisation here, it is what makes the shape of real
 * data representable. A session touches a handful of a catalogue, so the
 * (item, sequence) product is nearly empty by nature.
 *
 * <p>Sequence identifiers are kept ascending, which lets a child carrier be
 * aligned against its parent's by a single merge walk — needed because the
 * incremental prefix bound carries one value per sequence and the child's
 * sequences are always a subset of the parent's.
 */
public final class Carrier {

    private final int[] sequenceIds;
    private final List<List<Occurrence>> perSequence;

    private Carrier(int[] sequenceIds, List<List<Occurrence>> perSequence) {
        this.sequenceIds = sequenceIds;
        this.perSequence = perSequence;
    }

    public static Carrier empty() {
        return new Carrier(new int[0], List.of());
    }

    /** Builder that silently drops empty sequences, which is the whole point. */
    public static final class Builder {
        private final List<Integer> ids = new ArrayList<>();
        private final List<List<Occurrence>> lists = new ArrayList<>();

        public void add(int sequenceId, List<Occurrence> occurrences) {
            if (occurrences.isEmpty()) {
                return;
            }
            ids.add(sequenceId);
            lists.add(occurrences);
        }

        public Carrier build() {
            int[] out = new int[ids.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = ids.get(i);
            }
            return new Carrier(out, List.copyOf(lists));
        }
    }

    public int size() {
        return sequenceIds.length;
    }

    public boolean isEmpty() {
        return sequenceIds.length == 0;
    }

    public int sequenceId(int index) {
        return sequenceIds[index];
    }

    public List<Occurrence> occurrences(int index) {
        return perSequence.get(index);
    }

    /**
     * Index of {@code sequenceId} in this carrier, or -1. Both carriers keep
     * ascending identifiers, so callers aligning a child against its parent can
     * walk once rather than search repeatedly.
     */
    public int indexOf(int sequenceId) {
        int lo = 0;
        int hi = sequenceIds.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (sequenceIds[mid] == sequenceId) {
                return mid;
            }
            if (sequenceIds[mid] < sequenceId) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }
}
