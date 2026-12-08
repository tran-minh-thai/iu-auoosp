// SPDX-License-Identifier: MIT
package iuauoosp.compare;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How two configurations that produce <em>different</em> answers are compared.
 *
 * <p>an earlier scenario, an earlier scenario and an earlier scenario all ask the same question of different pairs: how far
 * apart are these two rankings, and how wrong is the value each reports for the
 * same pattern. Writing that three times would be three chances to define
 * Jaccard over a different denominator, or to handle a pattern that reached one
 * top-k but not the other in three different ways — and nothing in the output
 * would reveal the drift. It is defined once, here.
 *
 * <h2>Why the union, and why both sides rescore it</h2>
 *
 * <p>Jaccard is computed on the two top-k sets. Rank correlation cannot be: a
 * pattern in one top-k need not appear in the other, so the two rankings do not
 * cover the same objects. The union is taken instead and <em>every</em> pattern
 * in it is scored under both configurations, which is why {@link Scored} keeps
 * the miner alive rather than only its heap. Kendall tau-b is used because two
 * patterns can share an average utility exactly, and tau-b is the variant that
 * treats that as a tie instead of resolving it by input order.
 *
 * <h2>The error columns are about values, not sets</h2>
 *
 * <p>{@code relativeError} is computed per pattern as
 * {@code (reference − arm) / reference} over the union. It answers a different
 * question from Jaccard: not "did the arm pick the same patterns" but "when it
 * did pick the same pattern, was the number it printed the pattern's value".
 * A method can score a perfect Jaccard and still report every value wrong.
 */
public final class RankingComparison {

    /** Mines and keeps the machinery alive so patterns outside the top-k can still be scored. */
    public static Scored mine(QDatabase db, MinerConfig config) {
        PhaseTimer timer = new PhaseTimer();
        IuooMiner miner = new IuooMiner(db, config, new Counters(), timer);
        TopKHeap heap = miner.mine();
        List<Pattern> ranking = new ArrayList<>();
        Map<Pattern, Double> scores = new HashMap<>();
        for (TopKHeap.Entry entry : heap.sortedDescending()) {
            ranking.add(entry.pattern());
            scores.put(entry.pattern(), entry.averageUtility());
        }
        Scored scored = new Scored(miner, ranking, scores, heap.checksum(), timer);
        // Wired here rather than left to each runner to call: a check that has to
        // be remembered is a check that will be missing from the runner written
        // next. Every comparison scenario reaches its results through mine(), so
        // this is the one place that cannot be bypassed by accident.
        selfCheck(scored);
        return scored;
    }

    /**
     * The phase timer travels out with the result because <em>where</em> the time
     * goes decides which optimisation can help at all. an earlier scenario assumed occurrence
     * selection was the cost, made it cheaper on 97% of calls, and measured no
     * speed-up; without the phase split that finding has no explanation.
     */
    public record Scored(IuooMiner miner, List<Pattern> ranking,
                         Map<Pattern, Double> scores, String checksum,
                         PhaseTimer timer) {

        public Set<Pattern> patterns() {
            return new LinkedHashSet<>(ranking);
        }

        /**
         * Average utility under this configuration, computed on demand for a
         * pattern that did not reach its top-k. Without this the two rankings
         * would cover different objects and the correlation would be meaningless.
         */
        public double scoreOf(Pattern pattern) {
            return scores.computeIfAbsent(pattern, p -> miner.evaluate(p).averageUtility());
        }
    }

    /** Everything one reference-versus-arm comparison produces. */
    public record Result(double jaccard, double kendallTauB, long intersectionSize,
                         int unionSize, boolean sameTop1, List<Pattern> union,
                         double[] referenceScores, double[] armScores,
                         double errorMedian, double errorP90, double errorMax,
                         long patternsWhereArmUnderstates, long patternsWhereArmOverstates) {

        public Map<String, Object> asRow() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("jaccard_topk", jaccard);
            row.put("kendall_tau_b_over_union", kendallTauB);
            row.put("intersection_size", intersectionSize);
            row.put("union_size", unionSize);
            row.put("same_top1_pattern", sameTop1);
            row.put("relative_au_error_median", errorMedian);
            row.put("relative_au_error_p90", errorP90);
            row.put("relative_au_error_max", errorMax);
            row.put("patterns_where_arm_understates", patternsWhereArmUnderstates);
            row.put("patterns_where_arm_overstates", patternsWhereArmOverstates);
            return row;
        }
    }

    /**
     * Compares a result against itself and fails unless the comparison reports
     * perfect agreement. Every scenario that calls {@link #compare} should call
     * this once first.
     *
     * <h2>Why this exists as production code and not as a test</h2>
     *
     * <p>The tau-b denominator was wrong for two months. Re-running an earlier scenario, an earlier scenario,
     * an earlier scenario and an earlier scenario after the fix reproduced <em>every</em> previously reported
     * value to four decimals — the bug could not be seen on any real population,
     * because it only bites when a pair of patterns is tied in <em>both</em>
     * score vectors, and distinct average utilities almost never tie exactly.
     *
     * <p>So no amount of running the real scenarios would have found it. What
     * found it was a comparison whose answer is known in advance: a run against
     * itself, where every pair is tied in both vectors and the only admissible
     * answers are jaccard 1, tau 1, error 0. That is the one input on which the
     * plumbing cannot hide, and it costs one extra comparison per run — which is
     * why it belongs here, where all four scenarios go through it, rather than
     * in the single runner that happened to have it.
     *
     * @throws IllegalStateException if the identity comparison is not perfect
     */
    public static void selfCheck(Scored reference) {
        // The data-driven half of this check is only as good as the data: it can
        // only expose a tie-handling bug if the reference's own scores contain
        // ties, and on `baby` at k=10 they do not. Re-injecting the old
        // denominator and re-running that scenario passed cleanly — the check
        // ran over zero comparable pairs, which is unverified, not verified.
        //
        // So the invariant is also asserted on a fixed vector that is guaranteed
        // to contain ties. It costs ten pair comparisons, it does not depend on
        // which dataset is loaded, and it is the half that actually fires.
        double[] tied = {5, 5, 3, 3, 1};
        double onTies = kendallTauB(tied, tied);
        if (Math.abs(onTies - 1.0) > 1e-12) {
            throw new IllegalStateException(
                    "kendallTauB(x, x) = " + onTies + " on a vector with ties; only 1.0 is "
                            + "admissible. The tie handling in the tau-b denominator is wrong "
                            + "— this is the 2026-08-11 bug, which returned 0.8 here and was "
                            + "invisible on every real dataset.");
        }
        if (reference.ranking().isEmpty()) {
            return;
        }
        Result identity = compare(reference, reference);
        boolean ok = Math.abs(identity.jaccard() - 1.0) < 1e-12
                && Math.abs(identity.kendallTauB() - 1.0) < 1e-12
                && Math.abs(identity.errorMedian()) < 1e-12
                && Math.abs(identity.errorMax()) < 1e-12
                && identity.patternsWhereArmUnderstates() == 0
                && identity.patternsWhereArmOverstates() == 0;
        if (!ok) {
            throw new IllegalStateException(
                    "Comparing a result against itself did not report perfect agreement: "
                            + "jaccard=" + identity.jaccard()
                            + " tau=" + identity.kendallTauB()
                            + " errorMedian=" + identity.errorMedian()
                            + " errorMax=" + identity.errorMax()
                            + ". The comparison machinery is broken, so no row this run "
                            + "produces means anything. This is exactly how the tau-b "
                            + "denominator bug of 2026-08-11 was caught (it read 0.9947).");
        }
    }

    public static Result compare(Scored reference, Scored arm) {
        Set<Pattern> a = reference.patterns();
        Set<Pattern> b = arm.patterns();
        Set<Pattern> union = new LinkedHashSet<>(a);
        union.addAll(b);
        long intersection = a.stream().filter(b::contains).count();
        double jaccard = union.isEmpty() ? 1.0 : (double) intersection / union.size();

        List<Pattern> ordered = new ArrayList<>(union);
        double[] referenceScores = new double[ordered.size()];
        double[] armScores = new double[ordered.size()];
        for (int i = 0; i < ordered.size(); i++) {
            referenceScores[i] = reference.scoreOf(ordered.get(i));
            armScores[i] = arm.scoreOf(ordered.get(i));
        }

        List<Double> errors = new ArrayList<>();
        long understates = 0;
        long overstates = 0;
        for (int i = 0; i < ordered.size(); i++) {
            if (referenceScores[i] > 0) {
                double error = (referenceScores[i] - armScores[i]) / referenceScores[i];
                errors.add(error);
                if (error > 1e-12) {
                    understates++;
                } else if (error < -1e-12) {
                    // Recorded separately rather than folded into an absolute
                    // value: an arm that is a proven lower bound must never land
                    // here, and a table that only shows a magnitude cannot say so.
                    overstates++;
                }
            }
        }

        boolean sameTop1 = !reference.ranking().isEmpty() && !arm.ranking().isEmpty()
                && reference.ranking().get(0).equals(arm.ranking().get(0));

        return new Result(jaccard, kendallTauB(referenceScores, armScores), intersection,
                union.size(), sameTop1, ordered, referenceScores, armScores,
                percentile(errors, 0.50), percentile(errors, 0.90),
                errors.stream().mapToDouble(Double::doubleValue).max().orElse(0),
                understates, overstates);
    }

    /**
     * Pair counts behind {@link #kendallTauB}: {concordant, discordant, tied in both,
     * tied in x only, tied in y only}. Exported so a reported tau can be accompanied
     * by how many of its pairs were ties; the coefficient itself is unchanged.
     */
    public static long[] pairCounts(double[] x, double[] y) {
        long[] c = new long[5];
        for (int i = 0; i < x.length; i++) {
            for (int j = i + 1; j < x.length; j++) {
                double dx = Math.signum(x[i] - x[j]);
                double dy = Math.signum(y[i] - y[j]);
                if (dx == 0 && dy == 0) c[2]++;
                else if (dx == 0) c[3]++;
                else if (dy == 0) c[4]++;
                else if (dx * dy > 0) c[0]++;
                else c[1]++;
            }
        }
        return c;
    }

    public static double percentile(List<Double> values, double q) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compareTo);
        int index = (int) Math.min(sorted.size() - 1L, Math.round(q * (sorted.size() - 1)));
        return sorted.get(index);
    }

    /**
     * Kendall tau-b. Ties are frequent here because two patterns can share an
     * average utility exactly, and tau-b is the variant that accounts for them
     * instead of resolving them by input order.
     *
     * <h2>Corrected 2026-08-11 — the previous denominator was wrong</h2>
     *
     * <p>The earlier form summed {@code concordant + discordant + tiedX}, which
     * <em>added</em> the x-ties where tau-b <em>removes</em> them, and counted
     * pairs tied in both vectors on both sides. The definition is
     * {@code (C - D) / sqrt((n0 - n1)(n0 - n2))} with {@code n1} the pairs tied
     * in x and {@code n2} the pairs tied in y, so
     * {@code n0 - n1 = C + D + (tied in y only)} — the <em>other</em> vector's
     * exclusive ties, not this one's.
     *
     * <p>How it was caught: an earlier scenario carries an identity control arm that compares a
     * run against itself, and it printed tau = 0.9947 where only 1.0000 is
     * possible. The direct test is {@code kendallTauB(x, x)} on a vector with
     * ties — it returned 0.8. Every tau this project has reported on a tied
     * population was therefore biased <b>downward</b>: an earlier scenario (utility versus
     * support) and an earlier scenario (ranking margin) both call this. Their tau columns are
     * understated and must be re-run before being quoted; the jaccard and count
     * columns of those runs are unaffected, since they never touched this code.
     *
     * <p>When the denominator is 0 the coefficient is genuinely undefined —
     * neither vector orders anything, which happens when a vector is constant
     * and when the population has fewer than two elements. Elementwise-equal
     * inputs report 1.0, because the identity control must be able to read as
     * agreement; every other undefined case reports {@code NaN}. Returning 0.0
     * there would be worse than useless: 0.0 is a legal tau meaning "no
     * association measured", so a reader could not tell it apart from a real
     * measurement, and a single-pattern union would print as total disagreement.
     */
    public static double kendallTauB(double[] x, double[] y) {
        int n = x.length;
        long concordant = 0;
        long discordant = 0;
        long tiedBoth = 0;
        long tiedXOnly = 0;
        long tiedYOnly = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                double dx = Math.signum(x[i] - x[j]);
                double dy = Math.signum(y[i] - y[j]);
                if (dx == 0 && dy == 0) {
                    tiedBoth++;
                } else if (dx == 0) {
                    tiedXOnly++;
                } else if (dy == 0) {
                    tiedYOnly++;
                } else if (dx * dy > 0) {
                    concordant++;
                } else {
                    discordant++;
                }
            }
        }
        double pairs = concordant + discordant;
        double notTiedInX = pairs + tiedYOnly;
        double notTiedInY = pairs + tiedXOnly;
        double denominator = Math.sqrt(notTiedInX * notTiedInY);
        if (denominator == 0) {
            return java.util.Arrays.equals(x, y) ? 1.0 : Double.NaN;
        }
        return (concordant - discordant) / denominator;
    }

    private RankingComparison() {
    }
}
