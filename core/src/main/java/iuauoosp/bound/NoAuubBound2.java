// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.Carrier;

import java.util.Arrays;
import java.util.Set;

/**
 * Candidate 2 of the non-overlapping average-utility upper bound.
 *
 * <pre>
 *   NO-auub2(P) = sum over sequences i of  T_i( cardBound(P, S_i) * |P| ) / |P|
 * </pre>
 *
 * where {@code T_i(n)} is the sum of the n largest per-position utilities
 * u(x)*q(x,p,i) in sequence S_i.
 *
 * <h2>Why it is tighter than Candidate 1</h2>
 * Candidate 1 multiplies a count of occurrences by the single largest position
 * utility in the sequence, as if every position of every chosen occurrence were
 * the best one. They cannot be: chosen occurrences are position-disjoint, so
 * c occurrences of a length-m' pattern consume c*m' <em>distinct</em> positions,
 * and their total utility is at most the sum of the c*m' largest available. Since
 * {@code T_i(n) <= n * pmu_i}, Candidate 2 never exceeds Candidate 1, and it is
 * strictly smaller as soon as the top position utilities are not all equal.
 *
 * <h2>Safety, including under extension</h2>
 * Let S be a set of pairwise position-disjoint occurrences of an extension P' of
 * length m' &gt;= m, with |S| = c. The positions used across S are all distinct
 * and number c*m', so
 *
 * <pre>
 *   sum over o in S of ou(o) &lt;= T_i(c * m')
 * </pre>
 *
 * and the contribution to average utility is that divided by m'. Writing
 * {@code T_i(n)/n} for the mean of the top n, which is non-increasing in n, gives
 * {@code T_i(C*m')/m' = C * (T_i(C*m')/(C*m'))}, non-increasing in m' for fixed
 * C. The supremum over all extensions is therefore attained at {@code m' = m},
 * which is the value computed here. Combined with
 * {@code cardBound(P,S_i) >= card(P',S_i)}, the bound holds for P and for every
 * extension of P.
 *
 * <p>The monotonicity step is the one to check when editing this class: it is
 * what lets a bound evaluated at P prune a whole subtree, and it relies on the
 * mean of a top-n prefix falling as n grows, not on anything about the pattern.
 *
 * <h2>Cost</h2>
 * Per-sequence prefix sums over the position utilities sorted descending are
 * built once at construction, so each evaluation is one array lookup per
 * sequence. Memory is one double per position of the database.
 */
public final class NoAuubBound2 extends CardinalityDrivenBound {

    /** prefixSums[i][n] = sum of the n largest per-position utilities of sequence i. */
    private final double[][] prefixSums;

    public NoAuubBound2(QDatabase db) {
        this(db, CardinalityBound.ALL);
    }

    public NoAuubBound2(QDatabase db, Set<CardinalityBound.Refinement> refinements) {
        super(db, refinements);
        this.prefixSums = new double[db.size()][];
        for (QSequence s : db.sequences()) {
            double[] utilities = new double[s.length()];
            for (int p = 0; p < s.length(); p++) {
                utilities[p] = db.externalUtility(s.itemAt(p)) * s.quantityAt(p);
            }
            Arrays.sort(utilities);
            double[] sums = new double[utilities.length + 1];
            for (int n = 1; n <= utilities.length; n++) {
                // utilities is ascending, so the n-th largest sits at the tail.
                sums[n] = sums[n - 1] + utilities[utilities.length - n];
            }
            prefixSums[s.sequenceId()] = sums;
        }
    }

    @Override
    public String name() {
        return "no-auub-2";
    }

    @Override
    public double boundFrom(Pattern pattern, Carrier carrier, int[] cardinalities) {
        int m = pattern.length();
        double total = 0;
        for (int i = 0; i < cardinalities.length; i++) {
            int card = cardinalities[i];
            if (card <= 0) {
                continue;
            }
            double[] sums = prefixSums[carrier.sequenceId(i)];
            // Long arithmetic: cardinality times pattern length can exceed int
            // range on a large sequence before being capped by its length.
            long wanted = (long) card * m;
            int take = (int) Math.min(wanted, sums.length - 1L);
            total += sums[take] / m;
        }
        return total;
    }
}
