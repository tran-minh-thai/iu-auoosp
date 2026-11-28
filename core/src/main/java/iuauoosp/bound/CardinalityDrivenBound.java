// SPDX-License-Identifier: MIT
package iuauoosp.bound;

import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.occurrence.Carrier;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Shared machinery for the average-utility upper bounds: both candidates start
 * from the same per-sequence cardinality bound and differ only in what they
 * multiply it by.
 *
 * <p>Keeping the cardinality step in one place matters for more than tidiness.
 * Its safety argument is the delicate half of both bounds, and two copies would
 * be two places for that argument to drift apart while both keep compiling.
 *
 * <p>Subclasses receive the cardinalities already computed, so a caller that
 * needs them for something else — the incremental prefix bound does — does not
 * pay for them twice.
 */
public abstract class CardinalityDrivenBound implements UpperBound {

    protected final QDatabase db;
    private final CardinalityBound cardinality;
    private final Set<CardinalityBound.Refinement> refinements;

    /** Measurement scaffolding; see {@link CardinalityBound#useBitsetLemmaA}. */
    public void setAblationToggles(boolean bitsetLemmaA, boolean primitiveCountTable) {
        cardinality.useBitsetLemmaA = bitsetLemmaA;
        cardinality.usePrimitiveCountTable = primitiveCountTable;
    }

    protected CardinalityDrivenBound(QDatabase db, Set<CardinalityBound.Refinement> refinements) {
        this.db = db;
        this.cardinality = new CardinalityBound(db);
        EnumSet<CardinalityBound.Refinement> copy =
                EnumSet.noneOf(CardinalityBound.Refinement.class);
        copy.addAll(refinements);
        this.refinements = copy;
    }

    @Override
    public final double bound(Pattern pattern, Carrier carrier) {
        return boundFrom(pattern, carrier, cardinalityPerSequence(pattern, carrier));
    }

    /**
     * Cardinality bounds valid for the pattern and for every extension of it, one
     * per entry of the carrier and in the carrier's order. Sequences absent from
     * the carrier need no entry: the carrier is prefix-closed, so no extension has
     * a tuple there either.
     */
    public final int[] cardinalityPerSequence(Pattern pattern, Carrier carrier) {
        CardinalityBound.Repetitions repetitions = CardinalityBound.repetitionsOf(pattern);
        int[] out = new int[carrier.size()];
        for (int i = 0; i < carrier.size(); i++) {
            out[i] = cardinality.forSequence(pattern, carrier.sequenceId(i),
                    carrier.occurrences(i), repetitions, refinements);
        }
        return out;
    }

    /** The bound itself, from cardinalities the caller already has. */
    public abstract double boundFrom(Pattern pattern, Carrier carrier, int[] cardinalities);
}
