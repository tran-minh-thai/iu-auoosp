// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.Carrier;

import java.util.Set;

/**
 * Candidate 1 of the non-overlapping average-utility upper bound.
 *
 * <p>Input is the prefix-closed carrier of P, per the {@link UpperBound}
 * contract. That is what makes Lemma A below usable for extensions without any
 * regime test: the prefix of every carrier tuple of an extension is a carrier
 * tuple of P, because gaps survive truncation and the span upper bound only
 * shrinks.
 *
 * <pre>
 *   NO-auub(P) = sum over sequences i of  cardBound(P, S_i) * pmu(S_i)
 * </pre>
 *
 * with {@code pmu(S_i)} the largest per-position utility u(x)*q(x,p,i) anywhere
 * in S_i, and {@code cardBound} an upper bound on how many pairwise
 * position-disjoint occurrences any extension of P can have inside S_i.
 *
 * <h2>Safety statement</h2>
 * For every pattern P, every extension P' of P and every database D satisfying
 * the stated constraints, AU(P') &lt;= NO-auub(P).
 *
 * <p>Proof in three steps.
 * <ol>
 *   <li><b>Per-position averaging.</b> For any pattern Q and any occurrence o of
 *       Q in S_i, ou(o)/|Q| is the mean of |Q| terms u(q_j)*q(q_j,t_j,i), each of
 *       which is at most pmu(S_i). Hence ou(o)/|Q| &lt;= pmu(S_i). This is where
 *       the division by pattern length is absorbed, and it is why the bound does
 *       not divide by |P| at the end.</li>
 *   <li><b>Cardinality.</b> WMNOS(P',S_i)/|P'| &lt;= card(P',S_i) * pmu(S_i),
 *       where card is the number of occurrences in the optimal set.</li>
 *   <li><b>Monotone cardinality bound.</b> cardBound(P,S_i) &gt;= card(P',S_i),
 *       established by the two lemmas below.</li>
 * </ol>
 *
 * <h2>Lemma A, coordinate distinctness</h2>
 * For any set S of pairwise position-disjoint occurrences of a pattern of length
 * m and any coordinate j, the values t_j(o) over o in S are pairwise distinct:
 * two occurrences sharing t_j share a position. Hence |S| is at most the number
 * of distinct j-th coordinates among the enumerated occurrences.
 *
 * <h2>Lemma B, item multiplicity</h2>
 * Let r_x be how many times item x appears in P and c_x how many positions of
 * S_i carry x. Every occurrence uses r_x distinct positions carrying x and these
 * are disjoint across the set, so |S| * r_x &lt;= c_x. Under extension r_x can
 * only grow, so the bound computed at P also holds for every extension of P.
 *
 * <h2>The minSpan trap, and why the carrier removes it</h2>
 * Reading Lemma A off the <em>occurrence</em> list rather than the carrier is
 * unsound: the span lower bound need not hold for a shorter prefix, so an
 * extension can have occurrences whose prefixes are not occurrences of P, and
 * can even occur in a sequence where P itself does not. Measured on random
 * databases, deriving the bound from occurrence lists produced safety violations
 * whenever {@code minSpan > |P|}.
 *
 * <p>The carrier has no span lower bound and is therefore prefix-closed for every
 * parameter setting, so the trap disappears rather than being guarded against.
 * This is why the interface passes carriers.
 *
 * <h2>Rejected: greedy cardinality</h2>
 * Using the cardinality returned by earliest-finish greedy would be tighter, and
 * it is <b>unsafe</b>. Greedy is not cardinality-optimal once patterns can
 * interleave: measured against exhaustive enumeration it undercounts on 6.0% of
 * random instances for the pattern ABA under gap [0,2] span [3,8], and on 6.0%
 * for ABAB under gap [0,2] span [4,10]. It is optimal for m = 2, consistent with
 * the matching formulation, but that is not enough. The option is therefore not
 * offered here; this note exists so it is not reintroduced.
 */
public final class NoAuubBound1 extends CardinalityDrivenBound {

    private final double[] positionMaxUtility;

    public NoAuubBound1(QDatabase db) {
        this(db, CardinalityBound.ALL);
    }

    public NoAuubBound1(QDatabase db, Set<CardinalityBound.Refinement> refinements) {
        super(db, refinements);
        this.positionMaxUtility = new double[db.size()];
        for (QSequence s : db.sequences()) {
            double max = 0;
            for (int p = 0; p < s.length(); p++) {
                max = Math.max(max, db.externalUtility(s.itemAt(p)) * s.quantityAt(p));
            }
            positionMaxUtility[s.sequenceId()] = max;
        }
    }

    @Override
    public String name() {
        return "no-auub-1";
    }

    @Override
    public double boundFrom(Pattern pattern, Carrier carrier, int[] cardinalities) {
        double total = 0;
        for (int i = 0; i < cardinalities.length; i++) {
            if (cardinalities[i] > 0) {
                total += cardinalities[i] * positionMaxUtility[carrier.sequenceId(i)];
            }
        }
        return total;
    }



}
