// SPDX-License-Identifier: MIT
package iuauoosp.measure;

import iuauoosp.model.Pattern;

/**
 * Database-level average utility of a pattern.
 *
 * <p>Two normalizations are implemented because the paper reports one as the
 * main definition and the other as a variant. They produce different top-k
 * sets, so switching between them is a method comparison, not an ablation.
 *
 * <ul>
 *   <li>{@link Normalization#BY_PATTERN_LENGTH} (option A): sum of
 *       WMNOS(P, S_i) divided by |P|. Matches the classical high-average-utility
 *       convention and stays comparable with HANP-Miner and HUP-Miner.</li>
 *   <li>{@link Normalization#BY_OCCURRENCE_AND_LENGTH} (option B): divided in
 *       addition by the number of selected occurrences, giving utility per
 *       (occurrence, item) pair.</li>
 * </ul>
 */
public final class AverageUtility {

    public enum Normalization {
        BY_PATTERN_LENGTH,
        BY_OCCURRENCE_AND_LENGTH
    }

    private final Normalization normalization;

    public AverageUtility(Normalization normalization) {
        this.normalization = normalization;
    }

    public Normalization normalization() {
        return normalization;
    }

    /**
     * @param totalSelectedUtility sum over sequences of WMNOS(P, S_i)
     * @param totalSelectedOccurrences sum over sequences of the number of chosen occurrences
     */
    public double value(Pattern pattern, double totalSelectedUtility, long totalSelectedOccurrences) {
        int m = pattern.length();
        return switch (normalization) {
            case BY_PATTERN_LENGTH -> totalSelectedUtility / m;
            case BY_OCCURRENCE_AND_LENGTH -> totalSelectedOccurrences == 0
                    ? 0.0
                    : totalSelectedUtility / ((double) totalSelectedOccurrences * m);
        };
    }
}
