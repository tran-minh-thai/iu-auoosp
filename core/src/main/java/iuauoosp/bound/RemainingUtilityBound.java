// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.occurrence.Carrier;

import java.util.List;

/**
 * Control for an earlier scenario: a remaining-utility style bound of the
 * high-utility-sequential-pattern line, transplanted unchanged into the
 * non-overlapping setting.
 *
 * <p><b>Not usable for pruning, and the reason is not the one expected.</b> The
 * design note predicted this form would be safe but too loose to prune with.
 * Measured, the opposite holds on both counts. On the pattern it is evaluated on
 * it is the <em>tightest</em> of the bounds here — median over-estimation 1.50 on
 * {@code baby} against 3.68 for Candidate 1 and 2.71 for Candidate 2. And it is
 * <b>not safe for extensions</b>: it under-estimates the average utility of an
 * extension on 59 to 87 of 1789 extension pairs in every constraint setting
 * tried. Smallest instance found: pattern {@code 2} with a control value of 94,
 * while its extension {@code 2 1} has an exact average utility of 122.
 *
 * <p>The reason is structural. The value sums the utilities of the occurrences of
 * P, and an extension's occurrences are not built from those — appending a
 * position adds utility that the parent's occurrence list never contained. A
 * pattern-level bound and a subtree bound are different objects, and only the
 * second may prune a subtree.
 *
 * <p>It therefore reports {@link #isSubtreeSafe()} as false, and the miner
 * refuses to prune with it. It stays in the codebase because an earlier scenario needs it: a
 * comparison of pattern-level tightness that omitted the tightest known form
 * would be flattering the proposed bounds.
 */
public final class RemainingUtilityBound implements UpperBound {

    @Override
    public String name() {
        return "remaining-utility-control";
    }

    @Override
    public boolean isSubtreeSafe() {
        return false;
    }

    @Override
    public double bound(Pattern pattern, Carrier carrier) {
        // TODO: sum every enumerated occurrence utility per sequence, i.e.
        //   grant each occurrence its full utility as if no two of them competed
        //   for positions, then divide by |P|. Keep the formula in this file
        //   textually identical to the one printed in the paper; when they drift
        //   the paper is the thing that gets corrected, not the code.
        double sum = 0;
        for (int i = 0; i < carrier.size(); i++) {
            for (Occurrence o : carrier.occurrences(i)) {
                sum += o.utility();
            }
        }
        return sum / pattern.length();
    }
}
