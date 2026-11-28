// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Pattern;
import iuauoosp.occurrence.Carrier;

/**
 * Safe upper bound on the average utility of a pattern and of all its
 * extensions, used to prune candidates before the expensive exact selection.
 *
 * <p>Safety statement each implementation must carry, with full quantifiers, in
 * both the paper and its Javadoc: <em>for every pattern P, every extension P'
 * of P, and every database D satisfying the stated conditions,
 * AU(P') &lt;= bound(P)</em>. Showing that a bound is no larger than another
 * safe bound proves it is tighter, not that it is safe.
 *
 * <p>Every run records how often {@code bound < actual} was observed. That
 * count must be zero. It is evidence that the code matches the claim; it is not
 * evidence that the claim holds for all inputs.
 */
public interface UpperBound {

    String name();

    /**
     * Whether this bound holds for every extension of the pattern, not merely for
     * the pattern itself. Only a subtree-safe bound may prune a subtree.
     *
     * <p>The distinction is not academic. The remaining-utility form transplanted
     * from high-utility sequential mining is <em>tighter</em> than either
     * candidate here on the pattern it is evaluated on, and it fails the extension
     * direction on 3 to 5 percent of extension pairs in every configuration
     * measured. Comparing bounds on pattern-level tightness alone would therefore
     * recommend the one that loses genuine top-k patterns.
     */
    default boolean isSubtreeSafe() {
        return true;
    }

    /**
     * @param carrier the <b>prefix-closed carrier</b> of P: every tuple matching P
     *        whose gaps are valid and whose span is within maxSpan, with no span lower
     *        bound applied, held sparsely over the sequences that contain one. Passing the
     *        minSpan-filtered occurrence list instead would be unsound, because a
     *        bound derived from it need not hold for extensions whose prefixes fail
     *        the span lower bound.
     * @return upper bound on AU of P and of every extension of P
     */
    double bound(Pattern pattern, Carrier carrier);

    /** Bound that never prunes; the fallback arm of the worst-case scenario. */
    static UpperBound disabled() {
        return new UpperBound() {
            @Override
            public String name() {
                return "none";
            }

            @Override
            public double bound(Pattern pattern, Carrier carrier) {
                return Double.POSITIVE_INFINITY;
            }
        };
    }
}
