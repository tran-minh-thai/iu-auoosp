// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The adaptive selector: same answer, less time.
 *
 * <p>Every route of {@link iuauoosp.select.AdaptiveExactSelector} is exact, so
 * this belongs to the <b>ablation</b> table and not to the method comparison: the
 * top-k set must come out bit-identical to a pure window-dynamic-program run.
 * This runner asserts that on the result checksum and <b>aborts</b> if it fails,
 * because a reported speed-up on a changed answer is worse than no speed-up.
 *
 * <p>The number that decides whether the idea was worth anything is not the
 * speed-up but the <b>route distribution</b>. If the cheap routes almost never
 * fire, the adaptive selector is the window dynamic program plus an overhead, and
 * the honest report is that it does not help. The route counts travel into every
 * row so that outcome is visible rather than hidden behind an average.
 *
 * <p>Timing goes through the shared protocol. Unlike the sweep runners, the
 * timing here <em>is</em> the claim, so it may not be run at one repetition.
 */
public final class RunAdaptiveSelector {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));

        List<Integer> ks = new ArrayList<>();
        for (String token : parsed.get("k-values", "50").split(",")) {
            ks.add(Integer.parseInt(token.trim()));
        }

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        RunMetadata metadata = RunMetadata.create("adaptive-selector", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("comparison", "adaptive selector versus window DP; both exact, so the "
                + "top-k set must be identical and only the time may differ");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%5s %14s %14s %9s %10s %10s %10s%n",
                "k", "msWindow", "msAdaptive", "speedup", "noConflict", "gap0", "windowDp");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int k : ks) {
                MinerConfig windowConfig = new MinerConfig();
                windowConfig.constraints = constraints;
                windowConfig.k = k;
                windowConfig.maxPatternLength = parsed.getInt("max-pattern-length", 4);
                windowConfig.selector = MinerConfig.SelectorKind.WINDOW_DP;

                MinerConfig adaptiveConfig = windowConfig.copy();
                adaptiveConfig.selector = MinerConfig.SelectorKind.ADAPTIVE;

                TimingProtocol.Measured<RankingComparison.Scored> window =
                        protocol.measure(() -> RankingComparison.mine(db, windowConfig),
                                RankingComparison.Scored::checksum);
                TimingProtocol.Measured<RankingComparison.Scored> adaptive =
                        protocol.measure(() -> RankingComparison.mine(db, adaptiveConfig),
                                RankingComparison.Scored::checksum);

                String windowChecksum = window.value().checksum();
                String adaptiveChecksum = adaptive.value().checksum();
                if (!windowChecksum.equals(adaptiveChecksum)) {
                    throw new IllegalStateException(
                            "The adaptive selector changed the answer at k=" + k + ": window DP "
                            + "checksum " + windowChecksum + " but adaptive " + adaptiveChecksum
                            + ". Every route is supposed to be exact, so this is a defect in a "
                            + "route condition, not a tuning question. No timing from this run "
                            + "may be reported.");
                }

                Map<String, Long> routes = adaptive.value().miner().selectorRouteCounts();
                long total = routes.values().stream().mapToLong(Long::longValue).sum();
                double speedup = adaptive.meanMillis() > 0
                        ? window.meanMillis() / adaptive.meanMillis() : 0.0;

                System.out.printf("%5d %14s %14s %9.3f %10.4f %10.4f %10.4f%n",
                        k, window.cell(), adaptive.cell(), speedup,
                        share(routes, "NO_CONFLICT", total),
                        share(routes, "ENDPOINT_GAP_ZERO", total),
                        share(routes, "WINDOW_DP", total));

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", windowConfig.maxPatternLength);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("checksums_identical", true);
                measured.put("topk_checksum", windowChecksum);
                measured.put("selector_calls", total);
                for (Map.Entry<String, Long> entry : routes.entrySet()) {
                    measured.put("route_" + entry.getKey().toLowerCase(), entry.getValue());
                    measured.put("share_" + entry.getKey().toLowerCase(),
                            share(routes, entry.getKey(), total));
                }
                // Where the time actually goes. Without this the route share and
                // the speed-up cannot be reconciled: a route that fires on nearly
                // every call and saves nothing means selection was never the cost.
                for (Map.Entry<String, Object> phase
                        : window.value().timer().asRow().entrySet()) {
                    measured.put("window_" + phase.getKey(), phase.getValue());
                }
                for (Map.Entry<String, Object> phase
                        : adaptive.value().timer().asRow().entrySet()) {
                    measured.put("adaptive_" + phase.getKey(), phase.getValue());
                }
                measured.putAll(window.value().miner().candidateGenerationBreakdown());
                measured.put("speedup_mean", speedup);
                measured.put("separation", adaptive.separationFrom(window).name());
                measured.putAll(window.asRow("window"));
                measured.putAll(adaptive.asRow("adaptive"));

                out.writeRow(configuration, Map.of(
                                "sequence_count", db.size(),
                                "alphabet_size", db.characteristics().alphabetSize(),
                                "quantity_cv", db.characteristics().quantityCv()),
                        measured, Map.of("machine_invariant", false));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private static double share(Map<String, Long> routes, String key, long total) {
        return total == 0 ? 0.0 : (double) routes.getOrDefault(key, 0L) / total;
    }

    private RunAdaptiveSelector() {
    }
}
