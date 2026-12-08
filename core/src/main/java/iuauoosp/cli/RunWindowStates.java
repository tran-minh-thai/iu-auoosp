// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * State space of the exact window program inside the full miner, along the span maximum and
 * the pattern length.
 *
 * <p>The window program of {@link WmnosWindowDP} keeps one bit per <em>tracked</em> position of
 * the trailing window, so a window with {@code b} tracked positions has {@code 2^b} states. This
 * runner attaches the program's own observer to the miner and records, for each setting, the
 * numbers that cost depends on: the number of windows, the largest {@code b}, how many windows sit
 * exactly at the cap, the table sizes allocated and how many of those states are reachable (live).
 * Nothing here is a clock or a heap reading, so every column is machine-invariant.
 *
 * <p>The program refuses a window above {@link WmnosWindowDP#DEFAULT_MAX_TRACKED_POSITIONS}; the
 * miner does not catch that, so a refusal ends the run. It is recorded as {@code CAP_EXCEEDED}
 * with the tracked count and position that triggered it, never dropped, because a missing row
 * would read as a setting nobody asked for. A deterministic work budget (total states allocated)
 * stops settings that would run for hours; it is a count, not a time, and the status is
 * {@code WORK_BUDGET_EXCEEDED} with the states reached.
 */
public final class RunWindowStates {

    /** Raised by the observer when the allocated-state budget is spent. */
    private static final class WorkBudgetExceeded extends RuntimeException {
        WorkBudgetExceeded() {
            super("work budget", null, false, false);
        }
    }

    private static final class Tally implements WmnosWindowDP.WindowObserver {
        final long budget;
        long windows;
        long windowsAtCap;
        int maxTracked;
        long allocated;
        long live;
        long maxLive;
        long maxAllocatedInOneWindow;

        Tally(long budget) {
            this.budget = budget;
        }

        @Override
        public void onWindow(int trackedPositions, int occurrencesEndingHere) {
            windows++;
            if (trackedPositions == WmnosWindowDP.DEFAULT_MAX_TRACKED_POSITIONS) {
                windowsAtCap++;
            }
            maxTracked = Math.max(maxTracked, trackedPositions);
            long states = 1L << trackedPositions;
            maxAllocatedInOneWindow = Math.max(maxAllocatedInOneWindow, states);
            allocated += states;
            if (allocated > budget) {
                throw new WorkBudgetExceeded();
            }
        }

        @Override
        public void onLiveStates(int trackedPositions, long liveStates) {
            live += liveStates;
            maxLive = Math.max(maxLive, liveStates);
        }
    }

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        int k = parsed.getInt("k", 20);
        int gapMax = parsed.getInt("gap-max", 2);
        long budget = Long.parseLong(parsed.get("work-budget", "2000000000"));
        List<int[]> settings = new ArrayList<>();
        for (String span : parsed.get("span-max-values", "4,6,8,10,12,14,16,20,24,28").split(",")) {
            settings.add(new int[] {Integer.parseInt(span.trim()), parsed.getInt("max-pattern-length", 4)});
        }
        for (String len : parsed.get("length-values", "2,3,5,6").split(",")) {
            if (!len.isBlank()) {
                settings.add(new int[] {parsed.getInt("length-axis-span", 8), Integer.parseInt(len.trim())});
            }
        }

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        RunMetadata metadata = RunMetadata.create("window-states", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", RunMetadata.portable(sequenceFile));
        metadata.put("cap", WmnosWindowDP.DEFAULT_MAX_TRACKED_POSITIONS);
        metadata.put("work_budget_states", budget);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);
        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%6s %4s %-22s %9s %6s %8s %14s %14s%n",
                "span", "len", "status", "windows", "maxb", "atcap", "allocated", "live");

        Pattern refusal = Pattern.compile("Window at position (\\d+) tracks (\\d+) positions");
        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (int[] setting : settings) {
                int span = setting[0];
                int length = setting[1];
                MinerConfig config = new MinerConfig();
                config.constraints = new Constraints(0, gapMax, 2, span);
                config.k = k;
                config.maxPatternLength = length;
                config.selector = MinerConfig.SelectorKind.WINDOW_DP;
                Tally tally = new Tally(budget);
                config.windowObserver = tally;
                Counters counters = new Counters();
                String status = "ok";
                String checksum = "";
                int refusedAt = -1;
                int refusedTracked = -1;
                try {
                    TopKHeap heap = new IuooMiner(db, config, counters, new PhaseTimer()).mine();
                    checksum = heap.checksum();
                } catch (WorkBudgetExceeded e) {
                    status = "WORK_BUDGET_EXCEEDED";
                } catch (IllegalStateException e) {
                    Matcher m = refusal.matcher(String.valueOf(e.getMessage()));
                    if (!m.find()) {
                        throw e;
                    }
                    status = "CAP_EXCEEDED";
                    refusedAt = Integer.parseInt(m.group(1));
                    refusedTracked = Integer.parseInt(m.group(2));
                }
                System.out.printf("%6d %4d %-22s %9d %6d %8d %14d %14d%n", span, length, status,
                        tally.windows, tally.maxTracked, tally.windowsAtCap, tally.allocated, tally.live);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("gap_min", 0);
                configuration.put("gap_max", gapMax);
                configuration.put("span_min", 2);
                configuration.put("span_max", span);
                configuration.put("max_pattern_length", length);
                configuration.put("selector", "WINDOW_DP");
                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("status", status);
                measured.put("cap", WmnosWindowDP.DEFAULT_MAX_TRACKED_POSITIONS);
                measured.put("cap_refused_tracked_positions", refusedTracked);
                measured.put("cap_refused_at_position", refusedAt);
                measured.put("windows", tally.windows);
                measured.put("windows_at_cap", tally.windowsAtCap);
                measured.put("max_tracked_positions", tally.maxTracked);
                measured.put("span_over_max_tracked", tally.maxTracked == 0 ? "" : (double) span / tally.maxTracked);
                measured.put("states_allocated_total", tally.allocated);
                measured.put("states_live_total", tally.live);
                measured.put("states_live_max_window", tally.maxLive);
                measured.put("states_allocated_max_window", tally.maxAllocatedInOneWindow);
                // Arithmetic from the state count (one double and one int per state), not a heap reading.
                measured.put("table_bytes_largest_window", tally.maxAllocatedInOneWindow * 12L);
                measured.put("result_checksum", checksum);
                measured.putAll(counters.asRow());
                out.writeRow(configuration, Map.of("sequence_count", db.size(),
                        "alphabet_size", db.characteristics().alphabetSize()),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private RunWindowStates() {
    }
}
