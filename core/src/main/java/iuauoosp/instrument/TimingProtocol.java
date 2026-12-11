// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The statistical protocol, in one place, for every runner.
 *
 * <p>Before this existed each runner timed one single cold call and printed the
 * number. Forty-two recorded result files carry no repetition column at all, so
 * every millisecond figure produced so far is one un-warmed run. Those numbers
 * cannot be reported, and no amount of care in the surrounding prose fixes that.
 *
 * <h2>How many repetitions</h2>
 *
 * <p>The tier is taken from the <em>measured</em> duration of the last warm-up
 * call, not from a figure the caller declares:
 *
 * <table>
 *   <caption>Tiered repetition rule</caption>
 *   <tr><th>Observed single run</th><th>Repetitions</th></tr>
 *   <tr><td>&lt; 1 s</td><td>15</td></tr>
 *   <tr><td>1 – 10 s</td><td>10</td></tr>
 *   <tr><td>10 – 120 s</td><td>5</td></tr>
 *   <tr><td>&gt; 120 s</td><td>3</td></tr>
 * </table>
 *
 * <p>The earlier version of this rule read an {@code --expected-seconds} flag.
 * That is a guess supplied by whoever typed the command, and a guess one tier
 * too high silently buys the run fewer repetitions than the protocol requires —
 * the failure is invisible in the output, because the recorded repetition count
 * looks deliberate either way. Measuring costs one warm-up call that was going
 * to be discarded anyway.
 *
 * <h2>What comes out</h2>
 *
 * <p>Mean and sample standard deviation, for the {@code mean±sd} form that
 * belongs in the table cell itself; median with the quartiles, because a skewed
 * distribution has to be reported that way instead; and {@link #skewed()} so the
 * choice between the two is made from the data rather than by eye.
 *
 * <p>{@link Measured#separatedFrom} exists for the rule that a difference
 * smaller than measurement noise must not be published. A runner that wants to
 * claim one configuration is faster than another has to ask.
 */
public final class TimingProtocol {

    /** Outcome of comparing two measurements; see {@link Measured#separationFrom}. */
    public enum Separation {
        /** Clears both the resolution floor and two standard errors. */
        SEPARATED,
        /** Large enough to be worth resolving, but inside two standard errors. */
        NOT_SEPARATED,
        /** Smaller than this harness can resolve at all. Not the same as equal. */
        BELOW_RESOLUTION
    }

    /**
     * Relative difference below which no timing claim may be made.
     *
     * <p>Set from measurement, not from taste: the same code, same arguments, same
     * machine gave 3787 ms and 4743 ms in two JVM invocations (22.4%), and ranged
     * 3453–4743 ms across the session. Ten percent is deliberately below the
     * observed spread rather than above it — it is the point past which a single
     * pair of numbers stops being worthless, not the point past which it becomes
     * trustworthy. Between this floor and the observed spread, a claim needs
     * repeated invocations or a sign test.
     *
     * <p>The figure rests on a handful of invocations on one machine. It belongs in
     * the protocol row of the paper as a measured property of the harness, and it
     * should be re-measured on any machine the experiments move to.
     */
    public static final double BETWEEN_INVOCATION_FLOOR = 0.10;

    /**
     * Two-sided sign-test p-value for {@code favourable} of {@code total}
     * configurations falling one way, under a null of no effect.
     *
     * <p>This is the instrument for differences below {@link #BETWEEN_INVOCATION_FLOOR}.
     * Per-configuration magnitudes there are noise, but their <em>direction</em> is
     * not: 30 of 36 configurations faster is p = 0.00007 however imprecise each of
     * the 36 is. Two decisions in this project rest on it — the feasibility test
     * (30/36) and threshold raising (33/36) — and one was refused by it
     * (parent links, 23/36, p = 0.13).
     */
    public static double signTestPValue(int favourable, int total) {
        if (total <= 0 || favourable < 0 || favourable > total) {
            throw new IllegalArgumentException(
                    "favourable=" + favourable + " of total=" + total + " is not a count");
        }
        int tail = Math.min(favourable, total - favourable);
        double sum = 0;
        for (int i = 0; i <= tail; i++) {
            sum += binomial(total, i);
        }
        return Math.min(1.0, 2 * sum / Math.pow(2, total));
    }

    private static double binomial(int n, int k) {
        double result = 1;
        for (int i = 0; i < k; i++) {
            result = result * (n - i) / (i + 1);
        }
        return result;
    }

    /** Warm-up calls whose timings are thrown away. */
    private final int warmupRuns;
    /** When positive, overrides the tier derived from the observed duration. */
    private final int repetitionsOverride;
    private final boolean collectGarbageBetweenRepetitions;

    public TimingProtocol(int warmupRuns, int repetitionsOverride,
                          boolean collectGarbageBetweenRepetitions) {
        if (warmupRuns < 1) {
            throw new IllegalArgumentException(
                    "At least one warm-up call is required: the tier is read off it.");
        }
        this.warmupRuns = warmupRuns;
        this.repetitionsOverride = repetitionsOverride;
        this.collectGarbageBetweenRepetitions = collectGarbageBetweenRepetitions;
    }

    public static TimingProtocol standard() {
        return new TimingProtocol(3, 0, true);
    }

    /**
     * Runs the action under the protocol and returns its timings together with
     * the last value produced.
     *
     * @param action   the thing being measured, called once per warm-up and once
     *                 per repetition
     * @param identity a stable fingerprint of the result; it must not vary
     *                 between repetitions of one configuration, and a run where
     *                 it does is not reportable however plausible its timings
     */
    public <T> Measured<T> measure(Supplier<T> action, Function<T, String> identity) {
        return measure(action, identity, 0);
    }

    /**
     * As {@link #measure(Supplier, Function)}, but abandons the configuration once
     * it has consumed {@code budgetMillis} of wall time. A budget of zero or less
     * means no limit.
     *
     * <p>The budget is checked after the FIRST warm-up invocation, because that is
     * where a pathological configuration announces itself: the protocol otherwise
     * commits to several warm-ups plus several repetitions before anything can
     * object, so one slow configuration costs many times its own runtime. Cutting
     * after the first invocation bounds that to roughly one.
     *
     * <p>An abandoned configuration is still returned, carrying the timings it did
     * produce and {@link Measured#overTime()} set, so the caller can record it.
     * Dropping the row instead would make an unfinished cell look exactly like a
     * cell nobody asked for.
     *
     * <p>What this does NOT do: interrupt an invocation already running. A
     * configuration that never returns still hangs the run, because stopping
     * arbitrary computation in mid-flight is not safe and abandoning the thread
     * would leave it burning CPU underneath every later measurement -- corrupting
     * exactly the timings the run exists to collect. Bounding that case needs
     * cooperative cancellation inside the search itself.
     */
    public <T> Measured<T> measure(Supplier<T> action, Function<T, String> identity,
                                   double budgetMillis) {
        long started = System.nanoTime();
        long lastWarmupNanos = 0;
        T value = null;
        boolean overTime = false;
        for (int i = 0; i < warmupRuns; i++) {
            long t0 = System.nanoTime();
            value = action.get();
            lastWarmupNanos = System.nanoTime() - t0;
            if (spent(started) > budgetMillis && budgetMillis > 0) {
                overTime = true;
                break;
            }
        }
        if (overTime) {
            // The warm-up timing is the only measurement there is, and it is a
            // LOWER bound on what a full repetition would have cost.
            return new Measured<>(value, new double[] {lastWarmupNanos / 1e6},
                    warmupRuns, lastWarmupNanos / 1e6, collectGarbageBetweenRepetitions, true);
        }

        int repetitions = repetitionsOverride > 0
                ? repetitionsOverride
                : repetitionsFor(lastWarmupNanos / 1e9);

        double[] millis = new double[repetitions];
        int completed = 0;
        String reference = null;
        for (int rep = 0; rep < repetitions; rep++) {
            if (collectGarbageBetweenRepetitions) {
                System.gc();
            }
            long t0 = System.nanoTime();
            value = action.get();
            millis[rep] = (System.nanoTime() - t0) / 1e6;
            completed = rep + 1;

            String fingerprint = identity.apply(value);
            if (reference == null) {
                reference = fingerprint;
            } else if (!reference.equals(fingerprint)) {
                throw new IllegalStateException(
                        "The result changed between repetitions of one configuration ("
                                + reference + " then " + fingerprint + "). The run is not "
                                + "deterministic, so its timings measure two different "
                                + "computations and cannot be reported.");
            }
            if (spent(started) > budgetMillis && budgetMillis > 0
                    && completed < repetitions) {
                overTime = true;
                break;
            }
        }
        double[] kept = completed == repetitions
                ? millis
                : java.util.Arrays.copyOf(millis, Math.max(completed, 1));
        return new Measured<>(value, kept, warmupRuns,
                lastWarmupNanos / 1e6, collectGarbageBetweenRepetitions, overTime);
    }

    /**
     * Measures several actions that are compared with one another, interleaved: every
     * warm-up round and every repetition round runs each action once, and the order
     * inside a round rotates by one position from round to round.
     *
     * <p>Why. Measured one after another, each with its own warm-ups, the action
     * measured FIRST in the process came out 1.7% to 7.7% slower than the same code
     * measured last (certified-ranking scenario, arm order forward against reverse, on
     * five databases of 0.3 to 1.8 s per call). Three warm-up calls per action did not
     * remove it, so the cause is the age of the process, not the action's own warm-up.
     * Interleaving gives every action the same process age: each sits in each position
     * equally often when the number of rounds is a multiple of the number of actions,
     * and nearly so otherwise.
     *
     * <p>Repetitions. One count for all actions, the largest of the tiers their last
     * warm-ups call for, so no action gets fewer repetitions than the sequential
     * protocol would give it. With an override, the override.
     *
     * <p>Budget. Per action, on that action's own accumulated wall time, checked after
     * every call from the first warm-up on. An action over its budget leaves the
     * rotation and is returned with {@link Measured#overTime()} set and the timings it
     * produced; the others continue.
     *
     * @param positionsOut when not null, receives for each action the 1-based position
     *                     it held in each repetition round, in round order
     */
    public <T> List<Measured<T>> measureInterleaved(List<Supplier<T>> actions,
                                                    Function<T, String> identity,
                                                    double budgetMillisPerAction,
                                                    List<List<Integer>> positionsOut) {
        int n = actions.size();
        if (n == 0) {
            throw new IllegalArgumentException("at least one action is required");
        }
        List<T> values = new ArrayList<>(java.util.Collections.nCopies(n, null));
        double[] spentMillis = new double[n];
        double[] lastWarmupMillis = new double[n];
        boolean[] overTime = new boolean[n];
        String[] reference = new String[n];
        List<List<Double>> timings = new ArrayList<>();
        List<List<Integer>> positions = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            timings.add(new ArrayList<>());
            positions.add(new ArrayList<>());
        }
        int round = 0;
        for (int w = 0; w < warmupRuns; w++, round++) {
            for (int slot = 0; slot < n; slot++) {
                int i = (slot + round) % n;
                if (overTime[i]) {
                    continue;
                }
                long t0 = System.nanoTime();
                values.set(i, actions.get(i).get());
                double ms = (System.nanoTime() - t0) / 1e6;
                lastWarmupMillis[i] = ms;
                spentMillis[i] += ms;
                if (budgetMillisPerAction > 0 && spentMillis[i] > budgetMillisPerAction) {
                    // As in measure(): the warm-up is the only timing there is, a LOWER bound.
                    overTime[i] = true;
                    timings.get(i).add(ms);
                }
            }
        }
        int repetitions = repetitionsOverride;
        if (repetitions <= 0) {
            repetitions = 0;
            for (int i = 0; i < n; i++) {
                if (!overTime[i]) {
                    repetitions = Math.max(repetitions, repetitionsFor(lastWarmupMillis[i] / 1e3));
                }
            }
        }
        for (int rep = 0; rep < repetitions; rep++, round++) {
            int position = 0;
            for (int slot = 0; slot < n; slot++) {
                int i = (slot + round) % n;
                if (overTime[i]) {
                    continue;
                }
                position++;
                if (collectGarbageBetweenRepetitions) {
                    System.gc();
                }
                long t0 = System.nanoTime();
                T value = actions.get(i).get();
                double ms = (System.nanoTime() - t0) / 1e6;
                values.set(i, value);
                timings.get(i).add(ms);
                positions.get(i).add(position);
                spentMillis[i] += ms;
                String fingerprint = identity.apply(value);
                if (reference[i] == null) {
                    reference[i] = fingerprint;
                } else if (!reference[i].equals(fingerprint)) {
                    throw new IllegalStateException(
                            "The result of action " + i + " changed between repetitions ("
                                    + reference[i] + " then " + fingerprint + "). The run is "
                                    + "not deterministic, so its timings measure two different "
                                    + "computations and cannot be reported.");
                }
                if (budgetMillisPerAction > 0 && spentMillis[i] > budgetMillisPerAction
                        && rep + 1 < repetitions) {
                    overTime[i] = true;
                }
            }
        }
        List<Measured<T>> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double[] millis = timings.get(i).stream().mapToDouble(Double::doubleValue).toArray();
            out.add(new Measured<>(values.get(i), millis, warmupRuns, lastWarmupMillis[i],
                    collectGarbageBetweenRepetitions, overTime[i]));
            if (positionsOut != null) {
                positionsOut.add(positions.get(i));
            }
        }
        return out;
    }

    private static double spent(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1e6;
    }

    /**
     * The tiered rule for how many repetitions: shorter runs get more, not
     * fewer: measurement noise is roughly fixed in absolute terms, so it takes a
     * larger share of a shorter measurement.
     */
    public static int repetitionsFor(double observedSeconds) {
        if (observedSeconds < 1) {
            return 15;
        }
        if (observedSeconds <= 10) {
            return 10;
        }
        if (observedSeconds <= 120) {
            return 5;
        }
        return 3;
    }

    /** Timings of one configuration, plus the value the action produced. */
    public static final class Measured<T> {

        private final T value;
        private final double[] sortedMillis;
        private final double[] millisInOrder;
        private final int warmupRuns;
        private final double lastWarmupMillis;
        private final boolean gcBetweenRepetitions;
        private final boolean overTime;

        private Measured(T value, double[] millis, int warmupRuns,
                         double lastWarmupMillis, boolean gcBetweenRepetitions) {
            this(value, millis, warmupRuns, lastWarmupMillis, gcBetweenRepetitions, false);
        }

        private Measured(T value, double[] millis, int warmupRuns,
                         double lastWarmupMillis, boolean gcBetweenRepetitions,
                         boolean overTime) {
            this.overTime = overTime;
            this.value = value;
            this.millisInOrder = millis.clone();
            this.sortedMillis = millis.clone();
            Arrays.sort(this.sortedMillis);
            this.warmupRuns = warmupRuns;
            this.lastWarmupMillis = lastWarmupMillis;
            this.gcBetweenRepetitions = gcBetweenRepetitions;
        }

        /**
         * Wraps timings measured somewhere else — an external baseline runs in
         * its own process, so its durations arrive as an array rather than from
         * {@link #measure}. Summary and formatting are then shared with the
         * in-process arms instead of being written twice with two conventions.
         */
        public static <T> Measured<T> ofExternalTimings(T value, double[] millis,
                                                        int warmupRuns) {
            if (millis.length == 0) {
                throw new IllegalArgumentException("at least one timing is required");
            }
            return new Measured<>(value, millis, warmupRuns, Double.NaN, false);
        }

        public T value() {
            return value;
        }

        /**
         * True when the configuration was abandoned for exceeding its budget. Its
         * timings are then a LOWER bound, not a measurement, and must never be
         * compared against a configuration that ran to completion.
         */
        public boolean overTime() {
            return overTime;
        }

        public int repetitions() {
            return sortedMillis.length;
        }

        public double meanMillis() {
            double sum = 0;
            for (double m : sortedMillis) {
                sum += m;
            }
            return sum / sortedMillis.length;
        }

        /** Sample standard deviation; zero when a single repetition was run. */
        public double sdMillis() {
            int n = sortedMillis.length;
            if (n < 2) {
                return 0;
            }
            double mean = meanMillis();
            double sum = 0;
            for (double m : sortedMillis) {
                sum += (m - mean) * (m - mean);
            }
            return Math.sqrt(sum / (n - 1));
        }

        public double medianMillis() {
            return quantile(0.5);
        }

        public double p25Millis() {
            return quantile(0.25);
        }

        public double p75Millis() {
            return quantile(0.75);
        }

        public double minMillis() {
            return sortedMillis[0];
        }

        public double maxMillis() {
            return sortedMillis[sortedMillis.length - 1];
        }

        private double quantile(double q) {
            int n = sortedMillis.length;
            if (n == 1) {
                return sortedMillis[0];
            }
            double position = q * (n - 1);
            int lower = (int) Math.floor(position);
            int upper = (int) Math.ceil(position);
            double weight = position - lower;
            return sortedMillis[lower] * (1 - weight) + sortedMillis[upper] * weight;
        }

        /**
         * True when the mean is far enough from the median that {@code mean±sd}
         * would misdescribe the sample and the median with its quartiles should
         * be reported instead.
         *
         * <p>The threshold is a tenth of the median. It is a reporting-format
         * decision, not an inference, so it does not need a test behind it — but
         * it does need to be applied from the numbers rather than by eye, which
         * is the whole reason it is a method.
         */
        public boolean skewed() {
            double median = medianMillis();
            return median > 0 && Math.abs(meanMillis() - median) > 0.10 * median;
        }

        /**
         * Whether two measurements are separated, not separated, or below what this
         * harness can resolve at all.
         *
         * <h2>Why the third answer had to exist</h2>
         * The two-standard-error test alone gives <b>false positives</b>, and it did
         * so in this project. Three same-JVM, five-repetition measurements of one
         * cell (Yoochoose, {@code feasibility-test}, k = 50) returned ratios 0.82,
         * 0.99 and 1.04 — and the first reported "separated beyond noise". The
         * standard error is computed from repetitions <em>inside one JVM run</em>,
         * which on this workload is around 0.2% of the mean, while the same code in
         * a fresh JVM varies by 22%: measured 3787 ms against 4743 ms, and 3453 ms
         * to 4743 ms across the session. The test was answering a question about
         * repetition noise while being read as an answer about the code.
         *
         * <p>So a difference must now clear <b>both</b> the statistical test and a
         * floor set by the between-invocation spread. Below that floor the honest
         * answer is not "no difference" but "this instrument cannot tell", which is
         * why {@link Separation#BELOW_RESOLUTION} is distinct from
         * {@link Separation#NOT_SEPARATED} — reading the first as the second is how
         * an optimisation gets rejected for no reason, twice, as happened here.
         *
         * <p>Below the floor the instrument that does work is a <b>sign test over
         * many configurations</b>: direction survives noise that magnitude does not.
         * See {@link TimingProtocol#signTestPValue}.
         */
        public Separation separationFrom(Measured<?> other) {
            double scale = Math.max(Math.abs(meanMillis()), Math.abs(other.meanMillis()));
            double difference = Math.abs(meanMillis() - other.meanMillis());
            if (scale <= 0 || difference < BETWEEN_INVOCATION_FLOOR * scale) {
                return Separation.BELOW_RESOLUTION;
            }
            double se = Math.sqrt(
                    sdMillis() * sdMillis() / repetitions()
                            + other.sdMillis() * other.sdMillis() / other.repetitions());
            return difference > 2 * se ? Separation.SEPARATED : Separation.NOT_SEPARATED;
        }

        /**
         * True only when the difference is genuinely separated.
         *
         * <p>Kept so existing runners compile, but it now also requires clearing the
         * resolution floor. A {@code false} from this method no longer means "the
         * two are equal"; call {@link #separationFrom} to find out which kind of
         * {@code false} it is.
         */
        public boolean separatedFrom(Measured<?> other) {
            return separationFrom(other) == Separation.SEPARATED;
        }

        /** The table-cell form: {@code mean±sd}, or median with quartiles when skewed. */
        public String cell() {
            if (skewed()) {
                return String.format(java.util.Locale.ROOT, "%.1f [%.1f–%.1f]",
                        medianMillis(), p25Millis(), p75Millis());
            }
            // Locale.ROOT, not the platform default. On the measurement machine the
            // default locale writes a comma for the decimal point, which turned
            // "14.0" into "14,0" -- enough to fail the build, and a hazard in a
            // comma-separated file even though the writer quotes such values. A
            // number that describes a measurement should not depend on where the
            // machine thinks it is.
            return String.format(java.util.Locale.ROOT, "%.1f±%.1f", meanMillis(), sdMillis());
        }

        /** Columns for the raw result row, prefixed so several arms can share one row. */
        public Map<String, Object> asRow(String prefix) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(prefix + "_repetitions", repetitions());
            row.put(prefix + "_warmup_runs", warmupRuns);
            row.put(prefix + "_last_warmup_ms", round(lastWarmupMillis));
            row.put(prefix + "_gc_between_repetitions", gcBetweenRepetitions);
            row.put(prefix + "_mean_ms", round(meanMillis()));
            row.put(prefix + "_sd_ms", round(sdMillis()));
            row.put(prefix + "_median_ms", round(medianMillis()));
            row.put(prefix + "_p25_ms", round(p25Millis()));
            row.put(prefix + "_p75_ms", round(p75Millis()));
            row.put(prefix + "_min_ms", round(minMillis()));
            row.put(prefix + "_max_ms", round(maxMillis()));
            row.put(prefix + "_skewed", skewed());
            // Every individual timing, so a reader can recompute the summary or
            // plot the distribution without re-running anything.
            List<String> each = new ArrayList<>(millisInOrder.length);
            for (double m : millisInOrder) {
                each.add(String.valueOf(round(m)));
            }
            row.put(prefix + "_ms_each", String.join(";", each));
            return row;
        }

        private static double round(double v) {
            return Math.round(v * 1000.0) / 1000.0;
        }
    }
}
