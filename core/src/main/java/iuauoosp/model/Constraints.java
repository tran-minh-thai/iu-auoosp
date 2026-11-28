// SPDX-License-Identifier: MIT
package iuauoosp.model;

/**
 * Gap and span constraints of the IU-AUOOSP problem statement.
 *
 * <p>Gap is measured between consecutive matched positions as the number of
 * skipped positions: {@code gapMin <= t(j+1) - t(j) - 1 <= gapMax}. Span is
 * measured inclusively over the whole occurrence: {@code spanMin <= t(m) - t(1)
 * + 1 <= spanMax}. Both conventions are fixed here so that the definition in
 * the paper, the worked example and this implementation cannot drift apart.
 */
public record Constraints(int gapMin, int gapMax, int spanMin, int spanMax) {

    public Constraints {
        if (gapMin < 0 || gapMax < gapMin) {
            throw new IllegalArgumentException("Invalid gap range: [" + gapMin + "," + gapMax + "]");
        }
        if (spanMin < 1 || spanMax < spanMin) {
            throw new IllegalArgumentException("Invalid span range: [" + spanMin + "," + spanMax + "]");
        }
    }

    /** Constraint set under which neither gap nor span removes any occurrence. */
    public static Constraints unconstrained() {
        return new Constraints(0, Integer.MAX_VALUE - 1, 1, Integer.MAX_VALUE - 1);
    }

    /**
     * Same constraints with the span lower bound dropped. This is what defines
     * the prefix-closed carrier: gaps and the span upper bound both survive
     * truncation of a tuple, the span lower bound does not.
     */
    public Constraints withoutMinSpan() {
        return new Constraints(gapMin, gapMax, 1, spanMax);
    }

    public boolean gapOk(int previousPosition, int nextPosition) {
        int gap = nextPosition - previousPosition - 1;
        return gap >= gapMin && gap <= gapMax;
    }

    public boolean spanOk(int firstPosition, int lastPosition) {
        int span = lastPosition - firstPosition + 1;
        return span >= spanMin && span <= spanMax;
    }

    /**
     * Largest number of positions an occurrence may cover. Used by the
     * enumerator to bound its search window and by the memory model of the
     * worst-case scenario.
     */
    public int maxWindow() {
        return spanMax;
    }

    /** Stable textual form for the self-describing result files. */
    public String encode() {
        return "gap[" + gapMin + "," + gapMax + "]_span[" + spanMin + "," + spanMax + "]";
    }
}
