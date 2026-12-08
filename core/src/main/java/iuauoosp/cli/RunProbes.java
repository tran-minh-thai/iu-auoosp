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
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.probe.RegimeProbes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The regime characterisation, run on its own.
 *
 * <p>It comes before the main suite because its numbers decide whether the main
 * suite measures anything. Every figure it produces is machine-invariant, so the
 * rows carry no hardware dependence and can be compared across machines.
 *
 * <p>Candidate patterns are all patterns of the requested lengths over the items
 * that actually occur. On the small alphabets of the non-overlapping line that is
 * exhaustive and cheap; on a large alphabet it is not, and the runner says how
 * many patterns it examined so a reader can see the coverage rather than assume
 * it.
 */
public final class RunProbes {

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
        int patternLength = parsed.getInt("pattern-length", 2);
        int oracleLimit = parsed.getInt("oracle-limit", 18);
        int maxPatterns = parsed.getInt("max-patterns", 4096);
        int pairLimit = parsed.getInt("pair-limit",
                iuauoosp.probe.RegimeProbes.DEFAULT_PAIR_COUNT_LIMIT);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        // Which patterns the ratio is measured over is a modelling choice, not a
        // detail, and the two available choices answer different questions.
        //
        //   tuples -- every tuple of items of the given length. Exhaustive, and on
        //             a four-item genome that is sixteen patterns at length two,
        //             which is complete but tiny. On a large alphabet it is not
        //             reachable at all: one database here would need 1.7 billion.
        //   mined  -- the patterns the miner returns. This is the population the
        //             method's claims are about, and it is the same size whatever
        //             the alphabet, so databases stay comparable.
        //
        // The default stays `tuples` so older artifacts keep their meaning, and
        // the choice is written into every row: two populations under one column
        // is how a ratio measured at length one ended up beside one measured at
        // length two with nothing to tell them apart.
        String patternSource = parsed.get("pattern-source", "tuples");
        List<Pattern> patterns;
        int minedK = parsed.getInt("k", 20);
        if ("mined".equals(patternSource)) {
            MinerConfig mining = new MinerConfig();
            mining.constraints = constraints;
            mining.k = minedK;
            mining.maxPatternLength = parsed.getInt("max-pattern-length", 4);
            patterns = new ArrayList<>();
            for (TopKHeap.Entry entry
                    : new IuooMiner(db, mining, new Counters(), new PhaseTimer()).mine()
                            .sortedDescending()) {
                patterns.add(entry.pattern());
            }
            if (patterns.isEmpty()) {
                throw new IllegalStateException(
                        "The miner returned nothing, so there is no population to measure. "
                        + "A ratio over an empty set would be reported as zero and read as "
                        + "an absence of conflict.");
            }
        } else if ("tuples".equals(patternSource)) {
            patterns = patternsOfLength(db, patternLength, maxPatterns);
        } else {
            throw new IllegalArgumentException(
                    "--pattern-source must be 'tuples' or 'mined', got: " + patternSource);
        }

        RunMetadata metadata = RunMetadata.create("regime-probe", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("probe_pattern_source", patternSource);
        metadata.put("probe_pattern_length",
                "mined".equals(patternSource) ? "varies (mined)" : String.valueOf(patternLength));
        metadata.put("probe_patterns_examined", patterns.size());
        metadata.put("oracle_limit_occurrences", oracleLimit);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        RegimeProbes probes = new RegimeProbes(db);
        java.io.PrintWriter instanceOut = null;
        if (parsed.get("export-instances", "").equals("true")) {
            instanceOut = new java.io.PrintWriter(
                    java.nio.file.Files.newBufferedWriter(runDir.resolve("instances.csv")));
            instanceOut.println(RegimeProbes.INSTANCE_HEADER);
            final java.io.PrintWriter sink = instanceOut;
            probes.instanceSink = sink::println;
        }
        Map<String, Object> measured = new LinkedHashMap<>();
        measured.putAll(probes.constraintActivity(patterns, constraints, pairLimit));
        measured.putAll(probes.utilityHeterogeneity(patterns, constraints));
        measured.putAll(probes.selectionGaps(patterns, constraints, oracleLimit, pairLimit));
        measured.putAll(probes.windowStateSize(patterns, constraints));

        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("dataset", datasetName);
        configuration.put("gap_min", constraints.gapMin());
        configuration.put("gap_max", constraints.gapMax());
        configuration.put("span_min", constraints.spanMin());
        configuration.put("span_max", constraints.spanMax());
        configuration.put("pattern_length", patternLength);
        // Beside the count, never replacing it: a count alone cannot say whether
        // sixteen patterns are all there are or the first sixteen of many.
        configuration.put("pattern_source", patternSource);
        configuration.put("patterns_examined", patterns.size());
        configuration.put("oracle_limit", oracleLimit);
        configuration.put("pair_limit", pairLimit);

        QDatabase.Characteristics c = db.characteristics();
        Map<String, Object> datasetProperties = new LinkedHashMap<>();
        datasetProperties.put("sequence_count", c.sequenceCount());
        datasetProperties.put("total_length", c.totalLength());
        datasetProperties.put("alphabet_size", c.alphabetSize());
        datasetProperties.put("quantity_cv", c.quantityCv());

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            // Everything a probe reports is machine-invariant, so the timing map
            // is deliberately empty rather than filled with numbers that would
            // invite a hardware comparison.
            out.writeRow(configuration, datasetProperties, measured, Map.of());
        }

        if (instanceOut != null) {
            instanceOut.close();
        }
        System.out.println("run_id=" + metadata.runId());
        for (Map.Entry<String, Object> e : measured.entrySet()) {
            System.out.printf("  %-42s %s%n", e.getKey(), e.getValue());
        }
    }

    private static List<Pattern> patternsOfLength(QDatabase db, int length, int cap) {
        TreeSet<Integer> alphabet = new TreeSet<>();
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                alphabet.add(s.itemAt(p));
            }
        }
        List<Pattern> patterns = new ArrayList<>();
        for (int item : alphabet) {
            patterns.add(new Pattern(item));
        }
        for (int level = 1; level < length; level++) {
            List<Pattern> next = new ArrayList<>();
            for (Pattern p : patterns) {
                if (p.length() != level) {
                    continue;
                }
                for (int item : alphabet) {
                    next.add(p.extend(item));
                    if (next.size() > cap) {
                        throw new IllegalStateException(
                                "Enumerating every pattern of length " + length + " over an alphabet of "
                                        + alphabet.size() + " exceeds the cap of " + cap
                                        + ". Raise --max-patterns deliberately or probe a shorter "
                                        + "length; a silently truncated pattern set would make the "
                                        + "coverage look complete when it is not.");
                    }
                }
            }
            patterns = next;
        }
        return patterns;
    }

    private RunProbes() {
    }
}
