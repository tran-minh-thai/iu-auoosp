// SPDX-License-Identifier: MIT
package iuauoosp.model;

/**
 * One occurrence o = (t1,...,tm) of a pattern inside a single sequence,
 * together with its weighted utility ou(o) = sum_j u(p_j) * q(p_j, t_j, i).
 *
 * <p>Two occurrences conflict when they share at least one position. That is
 * strictly stronger than their position intervals [t1, tm] intersecting: two
 * occurrences may interleave and still be position-disjoint. The distinction is
 * the crux of the open case (a) of the WMNOS complexity theorem, so it is
 * exposed here as two separate predicates instead of one convenience method.
 *
 * <h2>TRIED AND REVERTED: a parent link instead of an array </h2>
 *
 * <p>The carrier of P·x is built by appending one position to the carrier of P, so
 * copying the parent tuple each time looked like pure waste: an earlier scenario measured the part
 * of candidate generation that is <em>not</em> arithmetic at 16.7% of runtime on
 * {@code OnlineRetail} and 19.9% on {@code Yoochoose}, over roughly a million
 * occurrences created. Storing (parent, appended position) and materialising the
 * tuple on demand should have removed it.
 *
 * <p>It made every dataset <b>slower</b> — 0.90x, 0.93x, 0.94x, 0.92x, all beyond
 * noise, with checksums unchanged. The reason is that the tuple is materialised
 * anyway: {@link iuauoosp.bound.CardinalityBound} with the coordinate-distinct
 * refinement of Lemma A walks every occurrence of every carrier and reads
 * {@code positions()[j]} for each pattern index, inside a phase worth 13–16% of
 * runtime. Deferring the allocation therefore does not avoid it; it only adds the
 * parent reference, the cached-array field, a pointer chase per access, and a
 * comparator that walks the chain instead of two arrays.
 *
 * <p>The lever this points at is the bound, not the representation: a
 * coordinate-distinct bound that did not need the full tuple would make the parent
 * link pay, and would itself save the 13–16%. Recorded here rather than in a commit
 * message because the next person to look at this file will have the same idea.
 */
public final class Occurrence {

    // Both representations share one field set, so that switching between them in
    // an ablation changes only how the tuple is stored — not the object layout.
    // Giving the parent-link arm extra fields would have made the two arms differ
    // in more than the thing under test.
    private final Occurrence parent;
    private final int position;
    private final int start;
    private final int length;
    private final double utility;
    private int[] positions;

    /** Materialised tuple. */
    public Occurrence(int[] positions, double utility) {
        if (positions.length == 0) {
            throw new IllegalArgumentException("an occurrence has at least one position");
        }
        this.parent = null;
        this.position = positions[positions.length - 1];
        this.start = positions[0];
        this.length = positions.length;
        this.utility = utility;
        this.positions = positions;
    }

    /** Parent link; the tuple is built only if something asks for it. */
    public Occurrence(Occurrence parent, int position, double utility) {
        this.parent = parent;
        this.position = position;
        this.start = parent.start;
        this.length = parent.length + 1;
        this.utility = utility;
        this.positions = null;
    }

    public int[] positions() {
        int[] cached = positions;
        if (cached == null) {
            cached = new int[length];
            Occurrence node = this;
            for (int i = length - 1; i >= 0; i--) {
                cached[i] = node.position;
                node = node.parent;
            }
            positions = cached;
        }
        return cached;
    }

    public double utility() {
        return utility;
    }

    public int length() {
        return length;
    }

    public int start() {
        return start;
    }

    public int end() {
        return position;
    }

    public int span() {
        return position - start + 1;
    }

    /**
     * Lexicographic order on the position tuple.
     *
     * <p>Walks the parent chain when either side is still lazy, so that sorting a
     * group does not materialise the whole carrier and silently undo the
     * representation under test.
     */
    public int compareLexicographically(Occurrence other) {
        if (positions == null || other.positions == null) {
            if (length == other.length && parent != null && other.parent != null) {
                int higher = parent.compareLexicographically(other.parent);
                return higher != 0 ? higher : Integer.compare(position, other.position);
            }
        }
        int[] left = positions();
        int[] right = other.positions();
        int shared = Math.min(left.length, right.length);
        for (int i = 0; i < shared; i++) {
            if (left[i] != right[i]) {
                return Integer.compare(left[i], right[i]);
            }
        }
        return Integer.compare(left.length, right.length);
    }

    /** True conflict relation of the problem: the two occurrences share a position. */
    public boolean sharesPositionWith(Occurrence other) {
        int[] mine = positions();
        int[] theirs = other.positions();
        int i = 0;
        int j = 0;
        while (i < mine.length && j < theirs.length) {
            if (mine[i] == theirs[j]) {
                return true;
            }
            if (mine[i] < theirs[j]) {
                i++;
            } else {
                j++;
            }
        }
        return false;
    }

    /** Interval relation used by the endpoint dynamic program. */
    public boolean intervalIntersects(Occurrence other) {
        return start() <= other.end() && other.start() <= end();
    }

    /**
     * Pair that is compatible in the true problem yet forbidden by the endpoint
     * dynamic program. Counting these is how the implementation reports whether
     * a given instance falls inside the regime where the endpoint recurrence is
     * provably optimal.
     */
    public boolean isCrossingCompatibleWith(Occurrence other) {
        return intervalIntersects(other) && !sharesPositionWith(other);
    }

    @Override
    public String toString() {
        int[] tuple = positions();
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < tuple.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(tuple[i] + 1);
        }
        return sb.append(")=").append(utility).toString();
    }
}
