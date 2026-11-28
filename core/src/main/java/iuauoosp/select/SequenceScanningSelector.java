// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QSequence;

import java.util.List;

/**
 * A selector that reads the sequence itself rather than only the enumerated
 * occurrence list.
 *
 * <p>A traversal that consumes positions as it scans can be steered by positions
 * that belong to no valid occurrence: a partial occurrence started at such a
 * position still takes positions while it waits, and those positions are then
 * unavailable to later occurrences. Such a rule cannot be reproduced from the
 * occurrence list, so it is given the positions in scan order and uses the list
 * only to report which enumerated occurrences it returned.
 */
public interface SequenceScanningSelector extends OccurrenceSelector {

    /**
     * @param sequence            the sequence the occurrences were enumerated in
     * @param pattern             the pattern being evaluated
     * @param scanPositions       ascending positions of {@code sequence} whose item
     *                            occurs in {@code pattern}; positions holding no
     *                            pattern item change nothing in a traversal and
     *                            may be omitted
     * @param occurrences         the enumerated occurrences, sorted by end position
     * @param countCrossingPairs  as in {@link OccurrenceSelector#select}
     */
    SelectionResult select(QSequence sequence, Pattern pattern, int[] scanPositions,
                           List<Occurrence> occurrences, boolean countCrossingPairs);

    /**
     * The plain entry point cannot be honoured: without the sequence the scan
     * order is unknown. Refusing is safer than guessing it from the list.
     */
    @Override
    default SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        throw new UnsupportedOperationException(
                name() + " scans the sequence and needs it; call select(sequence, pattern, "
                        + "scanPositions, occurrences, countCrossingPairs)");
    }
}
