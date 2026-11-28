// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Occurrence;
import iuauoosp.model.QDatabase;
import iuauoosp.occurrence.Carrier;
import iuauoosp.model.QSequence;

import java.util.HashMap;
import java.util.Map;

/**
 * Reuses the parent's occurrence-selection result to bound the child's, so that
 * a candidate which cannot reach the top-k never pays for an exact solve.
 *
 * <h2>The relation being exploited</h2>
 * Let W(P, S_i) be the maximum total utility of a set of pairwise
 * position-disjoint <em>carrier</em> tuples of P inside S_i. Take an optimal such
 * set for the child P·x and truncate every tuple by its last position. Truncation
 * preserves disjointness, and the carrier is prefix-closed, so the truncated
 * tuples form a feasible set for P. Since ou splits additively,
 *
 * <pre>
 *   W(P·x, S_i) &lt;= W(P, S_i) + card(P·x, S_i) * maxPositionUtility(x, S_i)
 * </pre>
 *
 * with maxPositionUtility(x, S_i) the largest u(x)*q(x,p,i) over positions p of
 * S_i carrying x. Because WMNOS is taken over occurrences, which are a subset of
 * the carrier, the same value also bounds WMNOS(P·x, S_i).
 *
 * <h2>What is carried down the search</h2>
 * One upper bound on W per sequence. It is seeded exactly at length one, where
 * every tuple is a single position and all of them are pairwise disjoint, so W is
 * just the sum. At each extension it is either recomputed from the relation above
 * or, when the child was solved exactly anyway, replaced by the exact value.
 *
 * <p>The replacement is only valid when the occurrence list and the carrier
 * coincide, that is when {@code minSpan <= |P|}. Below that the exact WMNOS is
 * taken over a strict subset of the carrier and is therefore not an upper bound
 * on W, so the derived value must be kept. This is the same span trap that
 * invalidates the endpoint recurrence, the occurrence-list form of the
 * cardinality bound and the naive pattern join; it is guarded here because,
 * unlike those, it concerns a value rather than a structure.
 *
 * <h2>What it may and may not prune</h2>
 * The relation bounds the child itself, not the child's descendants, so a
 * candidate failing this test still has its subtree explored — only its exact
 * evaluation is skipped. Subtree pruning remains the job of
 * {@link NoAuubBound1}. Skipping is result-preserving: the dynamic threshold only
 * rises, so a candidate below the current threshold is below the final one.
 */
public final class PrefixWeightBound {

    /** Sparse by (item, sequence); a dense array per item does not fit a real alphabet. */
    private final Map<Long, Double> maxPositionUtility = new HashMap<>();
    private final int sequenceCount;

    public PrefixWeightBound(QDatabase db) {
        this.sequenceCount = db.size();
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                int item = s.itemAt(p);
                double utility = db.externalUtility(item) * s.quantityAt(p);
                maxPositionUtility.merge(key(item, s.sequenceId()), utility, Math::max);
            }
        }
    }

    private static long key(int item, int sequenceId) {
        return ((long) item << 32) | (sequenceId & 0xffffffffL);
    }

    /**
     * Exact per-sequence W for a single-item pattern: every carrier tuple is one
     * position, distinct tuples occupy distinct positions, so no two conflict and
     * the optimum is the sum.
     */
    public double[] seed(Carrier carrier) {
        double[] weights = new double[carrier.size()];
        for (int i = 0; i < carrier.size(); i++) {
            double sum = 0;
            for (Occurrence o : carrier.occurrences(i)) {
                sum += o.utility();
            }
            weights[i] = sum;
        }
        return weights;
    }

    /**
     * Upper bound on W for the child, aligned to the child's carrier. The child's
     * sequences are a subset of the parent's, so each is looked up in the parent
     * rather than assumed to sit at the same index.
     */
    public double[] extend(Carrier parentCarrier, double[] parentWeights,
                           Carrier childCarrier, int appendedItem, int[] cardinalityBounds) {
        double[] child = new double[childCarrier.size()];
        for (int i = 0; i < childCarrier.size(); i++) {
            int sequenceId = childCarrier.sequenceId(i);
            int parentIndex = parentCarrier.indexOf(sequenceId);
            double base = parentIndex >= 0 ? parentWeights[parentIndex] : 0.0;
            double perItem = maxPositionUtility.getOrDefault(key(appendedItem, sequenceId), 0.0);
            child[i] = base + perItem * cardinalityBounds[i];
        }
        return child;
    }

    /** Average utility implied by a per-sequence weight bound. */
    public static double averageUtility(double[] weights, int patternLength) {
        double sum = 0;
        for (double w : weights) {
            sum += w;
        }
        return sum / patternLength;
    }
}
