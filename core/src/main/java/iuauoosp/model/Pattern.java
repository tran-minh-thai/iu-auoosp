// SPDX-License-Identifier: MIT
package iuauoosp.model;

import java.util.Arrays;

/** Pattern P = p1 p2 ... pm over the alphabet of single items. */
public final class Pattern implements Comparable<Pattern> {

    private final int[] items;

    public Pattern(int... items) {
        this.items = items.clone();
    }

    public int length() {
        return items.length;
    }

    public int itemAt(int index) {
        return items[index];
    }

    public int[] itemsView() {
        return items;
    }

    /** Pattern join used by candidate generation: append one item to the tail. */
    public Pattern extend(int item) {
        int[] next = Arrays.copyOf(items, items.length + 1);
        next[items.length] = item;
        return new Pattern(next);
    }

    /**
     * Base utility b(P) = sum of u(p_j). Under the external-only model of
     * HANP-Miner and HUP-Miner every occurrence of P has exactly this utility,
     * which is why occurrence selection there collapses to counting. It is kept
     * here to compute the degeneracy indicator of an earlier scenario.
     */
    public double baseUtility(QDatabase db) {
        double sum = 0;
        for (int item : items) {
            sum += db.externalUtility(item);
        }
        return sum;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Pattern other && Arrays.equals(items, other.items);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(items);
    }

    @Override
    public int compareTo(Pattern other) {
        return Arrays.compare(items, other.items);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(items[i]);
        }
        return sb.toString();
    }
}
