// SPDX-License-Identifier: MIT
package iuauoosp.miner;

import iuauoosp.model.Pattern;

import java.util.List;
import java.util.function.Function;

/**
 * Raises the dynamic top-k threshold before the deep search starts, by scoring
 * short patterns first and seeding the heap with them. Adapted from the
 * utility-raising strategies of the top-k high-utility sequential mining line;
 * under internal utility the level-one score is WMNOS divided by one, read
 * straight off the occurrence utilities, and the level-two score is obtained
 * through the same matching fast path the search uses.
 *
 * <h2>Why seeding cannot lose a pattern</h2>
 * Every value put into the heap is the <b>exact</b> average utility of a pattern
 * that genuinely exists, never an upper bound on it. The threshold is the k-th
 * largest value currently in the heap, so it stays at or below the k-th largest
 * exact value in the database, which is the final threshold. Nothing that
 * belongs in the top-k can therefore be pruned by it.
 *
 * <p>Seeding with a bound instead would break exactly this: a bound exceeds the
 * true value, so the threshold could rise above the true k-th value and prune a
 * genuine top-k pattern. The distinction is the reason this class takes an
 * evaluator and not a bound.
 *
 * <h2>Where the work is bounded</h2>
 * Level two is scanned in decreasing order of an upper bound on average utility,
 * so the loop can stop as soon as the running threshold reaches the next bound:
 * no remaining pair can beat it. A hard cap on the number of pairs evaluated
 * guards the case where that never happens. Both the number evaluated and the
 * number left unscored are reported, because a coverage limit that is not
 * reported reads as full coverage.
 *
 * <p>Skipping a pair is always safe: it only means the heap starts lower. The
 * pair is still visited by the main search.
 */
public final class ThresholdRaiser {

    /** What the raising pass actually did, for the invariant counters. */
    public record Outcome(int singlesEvaluated,
                          int pairsEvaluated,
                          int pairsSkippedByBound,
                          int pairsSkippedByCap,
                          double thresholdAfter) {
    }

    private ThresholdRaiser() {
    }

    public static Outcome raise(TopKHeap heap,
                                List<Pattern> singles,
                                List<LevelTwoSeeds.ScoredPair> pairs,
                                Function<Pattern, IuooMiner.Evaluation> evaluator,
                                int maxPairsEvaluated) {
        for (Pattern p : singles) {
            // A pattern without an occurrence under the constraints has value 0 and is not
            // a candidate (with a span minimum above 1 no single item has one). Offering
            // it would fill an unfilled heap with zero-valued entries and return them as
            // results when fewer than k patterns are eligible.
            double value = evaluator.apply(p).averageUtility();
            if (value > 0) {
                heap.offer(p, value);
            }
        }

        int evaluated = 0;
        int skippedByBound = 0;
        int skippedByCap = 0;

        for (int i = 0; i < pairs.size(); i++) {
            LevelTwoSeeds.ScoredPair pair = pairs.get(i);
            if (evaluated >= maxPairsEvaluated) {
                skippedByCap = pairs.size() - i;
                break;
            }
            // Pairs arrive in decreasing bound order, so once the threshold
            // reaches this bound nothing further can raise it.
            if (pair.upperBound() <= heap.threshold()) {
                skippedByBound = pairs.size() - i;
                break;
            }
            double value = evaluator.apply(pair.pattern()).averageUtility();
            if (value > 0) {
                heap.offer(pair.pattern(), value);
            }
            evaluated++;
        }

        return new Outcome(singles.size(), evaluated, skippedByBound, skippedByCap, heap.threshold());
    }
}
