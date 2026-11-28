// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Where does the exact selector refuse, and what happens then?
 *
 * <h2>The adversarial instances are built here, not loaded</h2>
 *
 * <p>The artifacts of the earlier an earlier scenario runs name datasets — {@code adv-a2-s8},
 * {@code adv-a2-long} — that are no longer on disk. A worst case that depends on
 * a file which can go missing is not reproducible, and the missing file is
 * discovered years later by whoever tries. The recipe is therefore in the code:
 * alphabet of two symbols, every position drawn uniformly so repeats are dense,
 * and the span swept upward until the selector refuses. Anyone can regenerate
 * the exact instances from the seed printed in the metadata.
 *
 * <h2>What "refuses" means, and why it is the right thing to measure</h2>
 *
 * <p>{@link WmnosWindowDP} tracks the occupancy of at most
 * {@value WmnosWindowDP#DEFAULT_MAX_TRACKED_POSITIONS} positions, because its
 * state space is exponential in that number. Beyond it the solver throws rather
 * than silently returning a wrong answer. That is the honest failure mode and it
 * is what this scenario locates: the largest span at which the exact selector
 * still runs, on the densest input the model admits.
 *
 * <h2>The fallback, stated as a measurement rather than as a promise</h2>
 *
 * <p>Past the refusal point the available fallback is earliest-finish greedy,
 * which always runs. The question a reader will ask is what it costs in
 * <em>answer</em>, not in time, so every instance below the refusal point is
 * solved both ways and the loss is reported. A fallback described without that
 * number is a promise; with it, it is a bound the reader can check.
 *
 * <p>Note what is deliberately not claimed: the loss measured here is on
 * adversarial instances built to be hard, so it is an upper end, not a typical
 * case. an earlier scenario measures the same gap on real data and the two must not be mixed.
 */
public final class RunWorstCase {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path outputDir = Path.of(parsed.get("out", "results"));
        long seed = Long.parseLong(parsed.get("seed", "20260811"));
        int alphabet = parsed.getInt("adversarial-alphabet", 2);
        int sequenceLength = parsed.getInt("adversarial-length", 60);
        int instances = parsed.getInt("instances", 200);
        int patternLength = parsed.getInt("max-pattern-length", 3);
        int gapMax = parsed.getInt("gap-max", 2);
        int spanFrom = parsed.getInt("span-from", 4);
        int spanTo = parsed.getInt("span-to", 32);

        RunMetadata metadata = RunMetadata.create("worst-case", parsed.get("label", ""));
        metadata.put("dataset", "adversarial-generated-in-runner");
        metadata.put("recipe", String.format(
                "alphabet=%d, length=%d, quantities uniform in [1,9], seed=%d, %d instances per span",
                alphabet, sequenceLength, seed, instances));
        metadata.put("tracked_position_cap", WmnosWindowDP.DEFAULT_MAX_TRACKED_POSITIONS);
        metadata.put("measures", "structure sizes, refusal point, greedy fallback loss; machine-invariant");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("adversarial case built in-runner: alphabet %d, length %d, seed %d%n",
                alphabet, sequenceLength, seed);
        System.out.printf("%6s %10s %14s %12s %14s %12s%n",
                "span", "cases", "occ/case (med)", "occ/case (max)", "exact refused", "greedy short");

        int lastFeasibleSpan = -1;
        int firstRefusingSpan = -1;

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int span = spanFrom; span <= spanTo; span += 4) {
                Constraints constraints = new Constraints(0, gapMax, 2, span);
                Random random = new Random(seed + span);
                WmnosWindowDP exact = new WmnosWindowDP(constraints);
                GreedyEarliestFinish greedy = new GreedyEarliestFinish();

                long ran = 0;
                long refused = 0;
                long greedyBelow = 0;
                long comparable = 0;
                double lossSum = 0;
                double lossMax = 0;
                List<Integer> occurrenceCounts = new ArrayList<>();

                for (int i = 0; i < instances; i++) {
                    List<Occurrence> occurrences =
                            adversarialOccurrences(random, alphabet, sequenceLength,
                                    constraints, patternLength);
                    if (occurrences.isEmpty()) {
                        continue;
                    }
                    occurrenceCounts.add(occurrences.size());
                    double exactValue;
                    try {
                        exactValue = exact.select(occurrences, false).totalUtility();
                        ran++;
                    } catch (IllegalStateException refusal) {
                        // The refusal is the measurement, not an error to swallow.
                        refused++;
                        continue;
                    }
                    SelectionResult fallback = greedy.select(occurrences, false);
                    if (exactValue > 0) {
                        comparable++;
                        double loss = (exactValue - fallback.totalUtility()) / exactValue;
                        lossSum += loss;
                        lossMax = Math.max(lossMax, loss);
                        if (fallback.totalUtility() < exactValue - 1e-9) {
                            greedyBelow++;
                        }
                    }
                }

                if (ran > 0) {
                    lastFeasibleSpan = span;
                }
                if (refused > 0 && firstRefusingSpan < 0) {
                    firstRefusingSpan = span;
                }

                double medianOcc = median(occurrenceCounts);
                int maxOcc = occurrenceCounts.stream().mapToInt(Integer::intValue).max().orElse(0);
                // Denominator carried with the mean: a loss averaged over zero
                // comparable instances is unverified, and printing 0.0000 for it
                // would read as "greedy lost nothing".
                double meanLoss = comparable == 0 ? Double.NaN : lossSum / comparable;

                System.out.printf("%6d %10d %14.1f %12d %14s %12s%n",
                        span, ran, medianOcc, maxOcc,
                        refused == 0 ? "none" : (refused + "/" + (ran + refused)),
                        comparable == 0 ? "not comparable"
                                : String.format("%.2f%% (%d/%d)", 100 * meanLoss, greedyBelow, comparable));

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("span_max", span);
                configuration.put("gap_max", gapMax);
                configuration.put("alphabet", alphabet);
                configuration.put("sequence_length", sequenceLength);
                configuration.put("max_pattern_length", patternLength);
                configuration.put("instances_requested", instances);
                configuration.put("seed", seed);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("instances_with_occurrences", ran + refused);
                measured.put("instances_solved_exactly", ran);
                measured.put("instances_refused_by_cap", refused);
                measured.put("occurrences_median", medianOcc);
                measured.put("occurrences_max", maxOcc);
                measured.put("comparable_instances", comparable);
                measured.put("greedy_mean_relative_loss", meanLoss);
                measured.put("greedy_max_relative_loss", comparable == 0 ? Double.NaN : lossMax);
                measured.put("greedy_below_exact_count", greedyBelow);

                out.writeRow(configuration, Map.of("workload", "adversarial-dense-repeats"),
                        measured, Map.of("machine_invariant", true));
            }
        }

        System.out.println();
        System.out.printf("largest span still solved exactly: %s%n",
                lastFeasibleSpan < 0 ? "none" : String.valueOf(lastFeasibleSpan));
        System.out.printf("first span the exact selector refuses: %s%n",
                firstRefusingSpan < 0 ? "not reached in the scanned range - refusal point UNDETERMINED"
                        : String.valueOf(firstRefusingSpan));
        System.out.println("Fallback on refusal: greedy earliest-finish, which always runs;");
        System.out.println("the 'greedy short' column is the price of that fallback, measured on the ANSWER, not on time.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * One adversarial instance: a dense two-symbol sequence and a pattern drawn
     * from the same alphabet, enumerated under the given constraints.
     */
    private static List<Occurrence> adversarialOccurrences(Random random, int alphabet,
                                                           int length, Constraints constraints,
                                                           int patternLength) {
        int[] items = new int[length];
        double[] quantities = new double[length];
        for (int i = 0; i < length; i++) {
            items[i] = 1 + random.nextInt(alphabet);
            quantities[i] = 1 + random.nextInt(9);
        }
        int[] patternItems = new int[patternLength];
        for (int j = 0; j < patternLength; j++) {
            patternItems[j] = 1 + random.nextInt(alphabet);
        }
        QSequence sequence = new QSequence(0, items, quantities);
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0);
        }
        QDatabase db = new QDatabase("adversarial", List.of(sequence), external);
        return new OccurrenceEnumerator(PositionDictionary.build(db), constraints, true, new Counters())
                .enumerate(new Pattern(patternItems), sequence);
    }

    private static double median(List<Integer> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Integer> sorted = new ArrayList<>(values);
        sorted.sort(Integer::compareTo);
        return sorted.get(sorted.size() / 2);
    }

    private RunWorstCase() {
    }
}
