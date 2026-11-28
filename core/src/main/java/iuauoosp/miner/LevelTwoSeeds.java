// SPDX-License-Identifier: MIT
package iuauoosp.miner;

import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the length-two patterns worth scoring before the deep search starts, and
 * orders them by how high they could possibly score.
 *
 * <p>Candidate pairs are read off the data rather than formed as the Cartesian
 * product of the alphabet. On a database with tens of thousands of distinct
 * items the product is astronomically larger than the set of pairs that actually
 * occur, and enumerating it would make threshold raising cost more than the
 * search it is meant to shorten.
 *
 * <p>The score attached to each pair is a genuine upper bound on its average
 * utility, not a heuristic: per sequence, the number of valid position pairs
 * times the largest utility any single such pair can carry, divided by the
 * pattern length. Ordering by it lets the caller stop as soon as the running
 * threshold passes the next score, since every remaining pair scores no higher.
 *
 * <p>The scan costs one pass over each sequence with a window of width maxSpan,
 * which is the same work the search would do at level two in any case.
 */
public final class LevelTwoSeeds {

    /** A length-two pattern together with an upper bound on its average utility. */
    public record ScoredPair(Pattern pattern, double upperBound) {
    }

    private LevelTwoSeeds() {
    }

    public static List<ScoredPair> discover(QDatabase db, Constraints constraints) {
        Map<Long, Double> scoreByPair = new HashMap<>();

        for (QSequence s : db.sequences()) {
            Map<Long, int[]> countPerPair = new HashMap<>();
            Map<Long, Double> maxUtilityPerPair = new HashMap<>();

            for (int p = 0; p < s.length(); p++) {
                int first = s.itemAt(p);
                double firstUtility = db.externalUtility(first) * s.quantityAt(p);

                long low = (long) p + 1 + constraints.gapMin();
                long high = Math.min((long) p + 1 + constraints.gapMax(),
                        (long) p + constraints.spanMax() - 1);
                low = Math.max(low, (long) p + constraints.spanMin() - 1);
                for (long q = low; q <= high && q < s.length(); q++) {
                    int position = (int) q;
                    int second = s.itemAt(position);
                    double utility = firstUtility
                            + db.externalUtility(second) * s.quantityAt(position);
                    long key = key(first, second);
                    countPerPair.computeIfAbsent(key, k -> new int[1])[0]++;
                    maxUtilityPerPair.merge(key, utility, Math::max);
                }
            }

            for (Map.Entry<Long, int[]> entry : countPerPair.entrySet()) {
                // Per sequence, at most this many pairs can be chosen and none is
                // worth more than the largest one available.
                double contribution = entry.getValue()[0] * maxUtilityPerPair.get(entry.getKey());
                scoreByPair.merge(entry.getKey(), contribution, Double::sum);
            }
        }

        List<ScoredPair> pairs = new ArrayList<>(scoreByPair.size());
        for (Map.Entry<Long, Double> entry : scoreByPair.entrySet()) {
            pairs.add(new ScoredPair(
                    new Pattern(firstOf(entry.getKey()), secondOf(entry.getKey())),
                    entry.getValue() / 2.0));
        }
        pairs.sort(Comparator.comparingDouble(ScoredPair::upperBound).reversed()
                .thenComparing(ScoredPair::pattern));
        return pairs;
    }

    private static long key(int first, int second) {
        return ((long) first << 32) | (second & 0xffffffffL);
    }

    private static int firstOf(long key) {
        return (int) (key >>> 32);
    }

    private static int secondOf(long key) {
        return (int) key;
    }
}
