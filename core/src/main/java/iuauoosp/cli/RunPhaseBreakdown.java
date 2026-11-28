// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where does the time actually go?
 *
 * <h2>Why this scenario earns its place despite being pure timing</h2>
 *
 * <p>Every number here is a wall clock, so the whole table is a feasibility
 * probe and none of it may be quoted as a performance result. It is still
 * the most decision-relevant probe in the project, because a phase share decides
 * <em>which optimisation can possibly help</em> before any of them is built.
 * That is not hypothetical: an earlier scenario assumed occurrence selection was the cost, made
 * it cheaper on 97% of calls and measured no speed-up — the phase split would
 * have predicted that outcome for the price of one run, and the whole
 * smooth-bound chain for exact occurrence selection was built on top of the
 * same unmeasured assumption.
 *
 * <h2>Preprocessing is separate and still counted</h2>
 *
 * <p>Preprocessing gets its own column and stays inside the total. Excluding it
 * flatters every comparison against a baseline that has to do the same work, and
 * a share computed over a total that omits a phase is not a share.
 *
 * <h2>Repetitions, and what the spread is for</h2>
 *
 * <p>The breakdown is measured over several repetitions and the row carries the
 * spread of each phase share, not just its mean. A share whose spread is wider
 * than the gap to the next phase cannot order the two, and a mean alone would
 * hide that. Under the project's four rules a difference below the 10% floor is
 * not a difference, and these shares are read the same way.
 */
public final class RunPhaseBreakdown {

    private static final String[] PHASES = {
            "preprocessing", "candidate_generation", "bound_evaluation",
            "occurrence_selection", "topk_maintenance"
    };

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        int repetitions = Math.max(3, parsed.getInt("repetitions", 7));
        int warmup = Math.max(1, parsed.getInt("warmup", 3));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = parsed.getInt("k", 50);
        config.maxPatternLength = parsed.getInt("max-pattern-length", 4);

        RunMetadata metadata = RunMetadata.create("phase-breakdown", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("warmup_runs", warmup);
        metadata.put("repetitions", repetitions);
        metadata.put("measurement_class",
                "FEASIBILITY PROBE: every column is a wall clock, "
                        + "and none may be cited as a performance result");
        metadata.put("preprocessing", "reported separately AND counted in the total");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        for (int i = 0; i < warmup; i++) {
            new IuooMiner(db, config, new Counters(), new PhaseTimer()).mine();
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        String checksum = null;
        boolean deterministic = true;
        for (int r = 0; r < repetitions; r++) {
            PhaseTimer timer = new PhaseTimer();
            Counters counters = new Counters();
            String c = new IuooMiner(db, config, counters, timer).mine().checksum();
            // A phase share measured across runs that returned different answers
            // would be a share of two different computations. Checked rather than
            // assumed, and reported rather than thrown, so the row says so.
            if (checksum == null) {
                checksum = c;
            } else if (!checksum.equals(c)) {
                deterministic = false;
            }
            rows.add(timer.asRow());
        }

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("dataset=%s  k=%d  warmup=%d  repetitions=%d  deterministic=%s%n%n",
                datasetName, config.k, warmup, repetitions, deterministic);
        System.out.printf("%-24s %12s %12s %12s%n", "phase", "ms (med)", "share %", "spread %");

        double totalMean = mean(rows, "wall_ms_total");
        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (String phase : PHASES) {
                String key = "wall_ms_" + phase;
                double[] shares = new double[rows.size()];
                for (int i = 0; i < rows.size(); i++) {
                    double total = ((Number) rows.get(i).get("wall_ms_total")).doubleValue();
                    shares[i] = total == 0 ? 0
                            : 100 * ((Number) rows.get(i).get(key)).doubleValue() / total;
                }
                double shareMean = meanOf(shares);
                double shareSpread = maxOf(shares) - minOf(shares);
                double msMean = mean(rows, key);

                System.out.printf("%-24s %12.2f %12.2f %12.2f%n",
                        phase, msMean, shareMean, shareSpread);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("phase", phase);
                configuration.put("k", config.k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", config.maxPatternLength);
                configuration.put("repetitions", repetitions);
                configuration.put("warmup", warmup);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("wall_ms_mean", msMean);
                measured.put("cpu_ms_mean", mean(rows, "cpu_ms_" + phase));
                measured.put("share_percent_mean", shareMean);
                measured.put("share_percent_min", minOf(shares));
                measured.put("share_percent_max", maxOf(shares));
                // The spread is the column that decides whether two phases can be
                // ordered at all. A share that moves more than the gap to its
                // neighbour orders nothing, and only this column reveals it.
                measured.put("share_percent_spread", shareSpread);
                measured.put("total_wall_ms_mean", totalMean);
                measured.put("checksum_stable_across_repetitions", deterministic);

                out.writeRow(configuration, Map.of("sequence_count", db.size()), measured,
                        Map.of("machine_invariant", false, "timing_class", "feasibility-probe"));
            }
        }

        System.out.println();
        System.out.printf("total: %.2f ms  ·  peak heap: %.1f MB%n",
                totalMean, mean(rows, "peak_heap_bytes") / 1e6);
        System.out.println("FEASIBILITY PROBE - no column here may be cited as a performance result.");
        if (!deterministic) {
            System.out.println("WARNING: the checksum changed between repetitions, so these shares belong "
                    + "to DIFFERENT computations and must not be read as one breakdown.");
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private static double mean(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToDouble(r -> ((Number) r.get(key)).doubleValue()).average().orElse(0);
    }

    private static double meanOf(double[] v) {
        double s = 0;
        for (double x : v) {
            s += x;
        }
        return v.length == 0 ? 0 : s / v.length;
    }

    private static double minOf(double[] v) {
        double m = Double.MAX_VALUE;
        for (double x : v) {
            m = Math.min(m, x);
        }
        return v.length == 0 ? 0 : m;
    }

    private static double maxOf(double[] v) {
        double m = -Double.MAX_VALUE;
        for (double x : v) {
            m = Math.max(m, x);
        }
        return v.length == 0 ? 0 : m;
    }

    private RunPhaseBreakdown() {
    }
}
