// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.measure.AverageUtility;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Entry point for one scenario run.
 *
 * <p>Scenario identifiers here are the same tokens used for the raw result
 * files and for the scenario numbers in the paper, so no reader ever has to
 * consult a mapping table.
 *
 * <p>Timing follows {@link iuauoosp.instrument.TimingProtocol}: the repetition
 * count comes from the measured warm-up rather than from a runtime the caller
 * declares, and the row carries mean, deviation, quartiles and every individual
 * timing. The {@code --expected-seconds} flag this used to read is gone — it
 * asked whoever typed the command to predict the answer, and a prediction one
 * tier too high bought the run fewer repetitions than the protocol requires
 * with nothing in the output to reveal it.
 */
public final class RunScenario {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        String scenario = parsed.require("scenario");
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        Path outputDir = Path.of(parsed.get("out", "results"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        if (parsed.flag("quantities-to-one")) {
            db = DatabaseLoader.withQuantitiesForcedToOne(db);
        }

        MinerConfig config = configFrom(parsed);
        RunMetadata metadata = RunMetadata.create(scenario, parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        int warmup = parsed.getInt("warmup", 3);
        int repetitionsOverride = parsed.getInt("repetitions", 0);
        metadata.put("warmup_runs", warmup);
        metadata.put("repetitions_override", repetitionsOverride);

        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        // Phase timings are per-repetition too, so they are collected alongside
        // and summarised the same way. Reporting a phase breakdown from one run
        // while the total carries a standard deviation would be two protocols in
        // one table.
        List<Map<String, Object>> phaseRows = new ArrayList<>();
        List<Counters> counterRuns = new ArrayList<>();
        QDatabase database = db;
        MinerConfig baseConfig = config;

        TimingProtocol protocol = new TimingProtocol(warmup, repetitionsOverride, true);
        TimingProtocol.Measured<TopKHeap> measured = protocol.measure(() -> {
            Counters counters = new Counters();
            PhaseTimer timer = new PhaseTimer();
            TopKHeap heap = new IuooMiner(database, baseConfig.copy(), counters, timer).mine();
            phaseRows.add(timer.asRow());
            counterRuns.add(counters);
            return heap;
        }, TopKHeap::checksum);

        // measure() calls the warm-up first and the repetitions after, in order,
        // so the measured repetitions are exactly the trailing entries.
        int measuredRuns = measured.repetitions();
        List<Map<String, Object>> measuredPhases =
                phaseRows.subList(phaseRows.size() - measuredRuns, phaseRows.size());
        Counters counters = counterRuns.get(counterRuns.size() - 1);
        if (counters.boundSafetyViolations() > 0) {
            throw new IllegalStateException(
                    "Upper bound under-estimated the exact value "
                            + counters.boundSafetyViolations()
                            + " times. The safety proof and the code disagree; fix before reporting.");
        }

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            Map<String, Object> configuration = new LinkedHashMap<>(config.asRow());
            configuration.put("dataset", datasetName);
            configuration.put("algorithm", parsed.get("algorithm", "IUOO-Miner"));
            configuration.put("result_checksum", measured.value().checksum());

            Map<String, Object> timings = new LinkedHashMap<>(measured.asRow("wall"));
            timings.putAll(summarise(measuredPhases));

            out.writeRow(configuration, describe(db), counters.asRow(), timings);
        }

        System.out.println("repetitions=" + measuredRuns + "  wall=" + measured.cell() + " ms");
        System.out.println("run_id=" + metadata.runId());
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * Mean and standard deviation of every numeric column across repetitions.
     * A column that is constant by design still gets a zero deviation rather
     * than being special-cased, so nothing has to decide which is which here.
     */
    private static Map<String, Object> summarise(List<Map<String, Object>> runs) {
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String key : runs.get(0).keySet()) {
            double sum = 0;
            for (Map<String, Object> run : runs) {
                sum += ((Number) run.get(key)).doubleValue();
            }
            double mean = sum / runs.size();
            double variance = 0;
            for (Map<String, Object> run : runs) {
                double v = ((Number) run.get(key)).doubleValue() - mean;
                variance += v * v;
            }
            double sd = runs.size() < 2 ? 0 : Math.sqrt(variance / (runs.size() - 1));
            summary.put(key + "_mean", mean);
            summary.put(key + "_sd", sd);
        }
        return summary;
    }

    private static Map<String, Object> describe(QDatabase db) {
        QDatabase.Characteristics c = db.characteristics();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sequence_count", c.sequenceCount());
        row.put("total_length", c.totalLength());
        row.put("avg_length", c.avgLength());
        row.put("max_length", c.maxLength());
        row.put("alphabet_size", c.alphabetSize());
        row.put("quantity_mean", c.quantityMean());
        row.put("quantity_cv", c.quantityCv());
        return row;
    }

    private static MinerConfig configFrom(Args parsed) {
        MinerConfig config = new MinerConfig();
        config.k = parsed.getInt("k", 20);
        config.constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 4));
        config.selector = MinerConfig.SelectorKind.valueOf(
                parsed.get("selector", "WINDOW_DP").toUpperCase().replace('-', '_'));
        config.normalization = AverageUtility.Normalization.valueOf(
                parsed.get("normalization", "BY_PATTERN_LENGTH").toUpperCase());
        // One three-way choice, spelled as one flag. The pair of booleans this
        // replaces could express "Candidate 1 off, Candidate 2 on", which the
        // miner silently read as Candidate 2 — a command line that did not mean
        // what it said.
        config.bound = MinerConfig.BoundKind.valueOf(
                parsed.get("bound", "CANDIDATE_2").toUpperCase().replace('-', '_'));
        config.usePositionDictionary = !parsed.flag("no-posdict");
        config.useThresholdRaising = !parsed.flag("no-raise");
        config.useIncrementalDp = !parsed.flag("no-incdp");
        config.usePatternJoin = !parsed.flag("no-patternjoin");
        config.restrictExtensionsToReachable = !parsed.flag("no-reachable-extensions");
        config.thresholdRaisingMaxPairs = parsed.getInt("raising-max-pairs", 1000);
        config.useMatchingFastPath = !parsed.flag("no-matching2");
        config.matchingFastPathMinSpan = parsed.getInt("matching2-min-span", 8);
        config.countCrossingPairs = parsed.flag("count-crossing-pairs");
        config.compareAgainstGreedy = parsed.flag("compare-greedy");
        config.verifyBoundSafety = !parsed.flag("no-verify-bound");
        config.quantitiesForcedToOne = parsed.flag("quantities-to-one");
        config.maxPatternLength = parsed.getInt("max-pattern-length", 10);
        config.seed = Long.parseLong(parsed.get("seed", "20260807"));
        config.timeLimitSeconds = Long.parseLong(parsed.get("time-limit", "3600"));
        return config;
    }

}
