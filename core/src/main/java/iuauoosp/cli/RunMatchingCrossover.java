// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.MaxWeightMatchingM2;
import iuauoosp.select.OccurrenceSelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Where the length-two fast path starts paying, measured under the protocol.
 *
 * <p>This number is not decoration: it sets {@code matchingFastPathMinSpan}, and
 * the default shipped in {@link iuauoosp.miner.MinerConfig} came from a sweep
 * that timed one cold call per span. A crossover read off cold timings is read
 * off the interpreter, not off the two algorithms, and the two arms do not warm
 * up at the same rate — the dynamic program allocates a state set per call while
 * the matching arm reuses one flow network, so whichever benefits more from JIT
 * moves the crossing point.
 *
 * <p>Both arms are exact, so the crossover only moves work between two correct
 * algorithms and no result depends on it. What depends on it is whether the
 * default helps or hurts, which is why it is measured rather than assumed.
 *
 * <p>Enumeration happens once, outside the measured region: the question is the
 * cost of selecting from a given occurrence list, and timing the enumerator
 * alongside would bury the difference under work both arms share.
 */
public final class RunMatchingCrossover {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path outputDir = Path.of(parsed.get("out", "results"));
        int instances = parsed.getInt("instances", 300);
        int sequenceLength = parsed.getInt("length", 60);
        long seed = Long.parseLong(parsed.get("seed", "20260807"));

        List<Integer> spans = new ArrayList<>();
        for (String token : parsed.get("spans", "4,6,8,10,12,14,16").split(",")) {
            spans.add(Integer.parseInt(token.trim()));
        }

        RunMetadata metadata = RunMetadata.create("MATCHING-CROSSOVER", parsed.get("label", ""));
        metadata.put("instances_per_span", instances);
        metadata.put("sequence_length", sequenceLength);
        metadata.put("seed", seed);
        metadata.put("warmup_runs", parsed.getInt("warmup", 3));
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%6s %10s %8s %18s %18s %8s %10s%n",
                "span", "occ/inst", "reps", "windowDP ms", "matching ms",
                "ratio", "separated");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int span : spans) {
                // gapMax defaults to the span, which leaves the gap constraint
                // non-binding. That is the worst case for the dynamic program
                // rather than a neutral choice: occurrences then spread across
                // the whole window, so the tracked-position count b approaches
                // the span and 2^b with it. Real configurations use narrow gaps,
                // where b stays small and the dynamic program is far cheaper —
                // so the crossover has to be swept over this axis too, not
                // pinned to its most DP-hostile value.
                int gapMax = parsed.getInt("gap-max", span);
                Constraints constraints = new Constraints(0, gapMax, 2, span);
                List<List<Occurrence>> workload =
                        buildWorkload(instances, sequenceLength, constraints, seed);
                long totalOccurrences = workload.stream().mapToLong(List::size).sum();

                OccurrenceSelector windowDp = new WmnosWindowDP(constraints);
                OccurrenceSelector matching = new MaxWeightMatchingM2(new WmnosWindowDP(constraints));

                TimingProtocol.Measured<Double> dpMeasured =
                        protocol.measure(() -> totalUtility(windowDp, workload), RunMatchingCrossover::key);
                TimingProtocol.Measured<Double> matchMeasured =
                        protocol.measure(() -> totalUtility(matching, workload), RunMatchingCrossover::key);

                // Both arms are exact, so agreeing is a precondition for the
                // timings meaning anything. A faster arm that selects differently
                // is not a faster arm.
                if (!key(dpMeasured.value()).equals(key(matchMeasured.value()))) {
                    throw new IllegalStateException(
                            "The two exact arms disagreed at span " + span + ": "
                                    + dpMeasured.value() + " versus " + matchMeasured.value()
                                    + ". One of them is not exact and no timing here is meaningful.");
                }

                double ratio = dpMeasured.meanMillis() / matchMeasured.meanMillis();
                var separation = dpMeasured.separationFrom(matchMeasured);
                boolean separated = separation == iuauoosp.instrument.TimingProtocol.Separation.SEPARATED;
                double occPerInstance = (double) totalOccurrences / instances;

                System.out.printf("%6d %10.1f %8d %18s %18s %7.2fx %10s%n",
                        span, occPerInstance, dpMeasured.repetitions(),
                        dpMeasured.cell(), matchMeasured.cell(), ratio, separated);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("span_max", span);
                configuration.put("gap_max", gapMax);
                configuration.put("instances", instances);
                configuration.put("sequence_length", sequenceLength);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("occurrences_per_instance", occPerInstance);
                measured.put("selected_utility_total", dpMeasured.value());
                measured.put("ratio_dp_over_matching", ratio);
                measured.put("separation", separation.name());

                Map<String, Object> timings = new LinkedHashMap<>(dpMeasured.asRow("window_dp"));
                timings.putAll(matchMeasured.asRow("matching"));

                out.writeRow(configuration, Map.of("workload", "synthetic-binary-alphabet"),
                        measured, timings);
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * Occurrence lists of the length-two pattern {@code 1 2}. Two distinct items
     * keep the start and end position sets disjoint, so the matching arm applies
     * rather than delegating to its fallback and actually gets measured.
     */
    private static List<List<Occurrence>> buildWorkload(int instances, int length,
                                                        Constraints constraints, long seed) {
        Random random = new Random(seed);
        List<List<Occurrence>> workload = new ArrayList<>(instances);
        for (int i = 0; i < instances; i++) {
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int p = 0; p < length; p++) {
                items[p] = 1 + random.nextInt(2);
                quantities[p] = 1 + random.nextInt(9);
            }
            QSequence sequence = new QSequence(i, items, quantities);
            QDatabase db = new QDatabase("crossover", List.of(sequence), Map.of(1, 1.0, 2, 1.0));
            List<Occurrence> occurrences = new OccurrenceEnumerator(
                    PositionDictionary.build(db), constraints, true, new Counters())
                    .enumerate(new Pattern(1, 2), sequence);
            if (!MaxWeightMatchingM2.applies(occurrences)) {
                throw new IllegalStateException(
                        "Instance " + i + " is not one the fast path handles, so this sweep would "
                                + "be timing the fallback against itself.");
            }
            workload.add(occurrences);
        }
        return workload;
    }

    private static double totalUtility(OccurrenceSelector selector, List<List<Occurrence>> workload) {
        double total = 0;
        for (List<Occurrence> occurrences : workload) {
            SelectionResult result = selector.select(occurrences, false);
            total += result.totalUtility();
        }
        return total;
    }

    /** Rounded so the equality check is not defeated by summation order. */
    private static String key(double totalUtility) {
        return String.format("%.6f", totalUtility);
    }
}
