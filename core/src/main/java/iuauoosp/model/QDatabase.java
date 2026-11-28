// SPDX-License-Identifier: MIT
package iuauoosp.model;

import java.util.List;
import java.util.Map;

/**
 * Quantitative sequence database D = {S_1,...,S_n} together with the external
 * utility table u(x).
 *
 * <p>{@link #characteristics()} produces the dataset row of
 * {@code tab_dataset_characteristics}. It is computed from the loaded data
 * rather than transcribed from a survey paper, because dataset sizes quoted
 * second-hand are one of the cheapest things for a reviewer to falsify.
 */
public final class QDatabase {

    private final String name;
    private final List<QSequence> sequences;
    private final Map<Integer, Double> externalUtility;

    /**
     * The model requires every external utility to be strictly positive and finite,
     * as {@link QSequence} already requires of every quantity. Nothing downstream
     * re-checks it, yet several results depend on it: the upper bounds sum
     * position weights, and {@link iuauoosp.miner.TopKHeap#threshold()} reports
     * 0.0 rather than minus infinity while the heap is not full, which prunes
     * nothing only because no bound and no average utility can be negative.
     */
    public QDatabase(String name, List<QSequence> sequences, Map<Integer, Double> externalUtility) {
        for (Map.Entry<Integer, Double> entry : externalUtility.entrySet()) {
            double u = entry.getValue();
            if (!(u > 0) || Double.isInfinite(u)) {
                throw new IllegalArgumentException("external utility of item " + entry.getKey()
                        + " must be strictly positive and finite, got " + u);
            }
        }
        this.name = name;
        this.sequences = List.copyOf(sequences);
        this.externalUtility = Map.copyOf(externalUtility);
    }

    public String name() {
        return name;
    }

    public List<QSequence> sequences() {
        return sequences;
    }

    public int size() {
        return sequences.size();
    }

    public double externalUtility(int item) {
        Double u = externalUtility.get(item);
        if (u == null) {
            throw new IllegalStateException("No external utility for item " + item);
        }
        return u;
    }

    /**
     * Descriptive statistics reported for every dataset. The last two entries
     * are the ones that explain why a method is strong on one dataset and weak
     * on another, so they are collected here rather than left to ad-hoc scripts.
     *
     * TODO: fill in avgOccurrencesPerLength2Pattern and
     * avgOccurrencesPerLength3Pattern by delegating to the occurrence
     * enumerator once constraints are known; they are constraint-dependent and
     * therefore belong to a probe run, not to loading.
     */
    public Characteristics characteristics() {
        long totalLength = 0;
        int maxLength = 0;
        java.util.Set<Integer> alphabet = new java.util.HashSet<>();
        double qSum = 0;
        double qSumSq = 0;
        long qCount = 0;
        for (QSequence s : sequences) {
            totalLength += s.length();
            maxLength = Math.max(maxLength, s.length());
            for (int p = 0; p < s.length(); p++) {
                alphabet.add(s.itemAt(p));
                double q = s.quantityAt(p);
                qSum += q;
                qSumSq += q * q;
                qCount++;
            }
        }
        double qMean = qCount == 0 ? 0 : qSum / qCount;
        double qVar = qCount == 0 ? 0 : Math.max(0, qSumSq / qCount - qMean * qMean);
        double qCv = qMean == 0 ? 0 : Math.sqrt(qVar) / qMean;
        return new Characteristics(
                name,
                sequences.size(),
                totalLength,
                sequences.isEmpty() ? 0 : (double) totalLength / sequences.size(),
                maxLength,
                alphabet.size(),
                qMean,
                qCv,
                Double.NaN,
                Double.NaN);
    }

    public record Characteristics(
            String dataset,
            int sequenceCount,
            long totalLength,
            double avgLength,
            int maxLength,
            int alphabetSize,
            double quantityMean,
            double quantityCv,
            double avgOccurrencesPerLength2Pattern,
            double avgOccurrencesPerLength3Pattern) {
    }
}
