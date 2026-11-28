// SPDX-License-Identifier: MIT
package iuauoosp.model;

/**
 * One quantitative single-item sequence S_i.
 *
 * <p>Position {@code p} carries item {@code items[p]} and internal utility
 * {@code quantities[p]} &gt; 0. Positions are 0-based internally and reported
 * 1-based in traces so that logs line up with the worked example in the paper.
 *
 * <p>The order of {@code items} is part of the problem definition, not an
 * incidental storage order: every measure of IU-AUOOSP is defined over
 * positions. No transformation may reorder this array.
 */
public final class QSequence {

    private final int sequenceId;
    private final int[] items;
    private final double[] quantities;

    public QSequence(int sequenceId, int[] items, double[] quantities) {
        if (items.length != quantities.length) {
            throw new IllegalArgumentException("items and quantities differ in length");
        }
        for (double q : quantities) {
            if (!(q > 0)) {
                throw new IllegalArgumentException("internal utility must be strictly positive");
            }
        }
        this.sequenceId = sequenceId;
        this.items = items;
        this.quantities = quantities;
    }

    public int sequenceId() {
        return sequenceId;
    }

    public int length() {
        return items.length;
    }

    public int itemAt(int position) {
        return items[position];
    }

    public double quantityAt(int position) {
        return quantities[position];
    }

    public int[] itemsView() {
        return items;
    }
}
