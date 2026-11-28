// SPDX-License-Identifier: MIT
package iuauoosp.occurrence;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Enumerates every valid occurrence of a pattern inside one sequence under the
 * gap and span constraints, and attaches the weighted utility ou(o) to each.
 *
 * <p>The returned list is sorted by end position, which is the order the
 * endpoint dynamic program requires. Sorting here rather than inside the
 * selector keeps every selector — exact, greedy and exhaustive — reading the
 * same input, so a difference between them can only come from the selection
 * rule.
 */
public final class OccurrenceEnumerator {

    private final PositionDictionary dictionary;
    private final Constraints constraints;
    private final boolean usePositionDictionary;
    private final Counters counters;

    public OccurrenceEnumerator(PositionDictionary dictionary,
                                Constraints constraints,
                                boolean usePositionDictionary,
                                Counters counters) {
        this.dictionary = dictionary;
        this.constraints = constraints;
        this.usePositionDictionary = usePositionDictionary;
        this.counters = counters;
    }

    public List<Occurrence> enumerate(Pattern pattern, QSequence sequence) {
        QDatabase db = dictionary.database();
        int m = pattern.length();
        double[] externalUtility = new double[m];
        int[][] candidatePositions = new int[m][];
        for (int j = 0; j < m; j++) {
            int item = pattern.itemAt(j);
            externalUtility[j] = db.externalUtility(item);
            candidatePositions[j] = usePositionDictionary
                    ? dictionary.positions(item, sequence.sequenceId())
                    : PositionDictionary.rescan(sequence, item);
        }

        List<Occurrence> out = new ArrayList<>();
        int[] chosen = new int[m];
        extend(0, 0, 0.0, chosen, candidatePositions, externalUtility, sequence, out);
        out.sort(Comparator.comparingInt(Occurrence::end).thenComparingInt(Occurrence::start));
        counters.addOccurrencesEnumerated(out.size());
        return out;
    }

    private void extend(int depth,
                        int fromIndex,
                        double accumulatedUtility,
                        int[] chosen,
                        int[][] candidatePositions,
                        double[] externalUtility,
                        QSequence sequence,
                        List<Occurrence> out) {
        int m = chosen.length;
        int[] positions = candidatePositions[depth];
        for (int idx = fromIndex; idx < positions.length; idx++) {
            int p = positions[idx];
            if (depth > 0) {
                int previous = chosen[depth - 1];
                if (p <= previous) {
                    continue;
                }
                if (!constraints.gapOk(previous, p)) {
                    // Positions are ascending, so once the gap upper bound is
                    // exceeded no later position of this item can satisfy it.
                    if (p - previous - 1 > constraints.gapMax()) {
                        break;
                    }
                    continue;
                }
                if (p - chosen[0] + 1 > constraints.spanMax()) {
                    break;
                }
            }
            chosen[depth] = p;
            double utility = accumulatedUtility + externalUtility[depth] * sequence.quantityAt(p);
            if (depth == m - 1) {
                if (constraints.spanOk(chosen[0], p)) {
                    out.add(new Occurrence(chosen.clone(), utility));
                }
            } else {
                extend(depth + 1, 0, utility, chosen, candidatePositions, externalUtility, sequence, out);
            }
        }
    }
}
