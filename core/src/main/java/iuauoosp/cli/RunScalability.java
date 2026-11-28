// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How does the method scale along database size and sequence length?
 *
 * <h2>Two kinds of column, and they must not be read the same way</h2>
 *
 * <ul>
 *   <li><b>Work counts</b> — candidates generated, occurrences enumerated,
 *       selector calls, nodes visited. These are properties of the algorithm on
 *       the input: the same input produces the same counts on any machine, in
 *       any language. They are machine-invariant and may be quoted directly.</li>
 *   <li><b>Wall time.</b> A probe until it is re-measured on an independent
 *       machine with a baseline. It travels in the row so the two can be
 *       compared, and it is flagged so it cannot be quoted by accident.</li>
 * </ul>
 *
 * <p>The scaling claim the paper needs is about the counts, not the clock. If
 * candidates grow linearly in the number of sequences and the clock does not,
 * the discrepancy is about this machine; if the counts themselves grow
 * super-linearly, that is a fact about the algorithm and no faster machine will
 * remove it.
 *
 * <h2>Subsets are prefixes, never samples</h2>
 *
 * <p>Every measure in this problem is defined on position order, so a random
 * sample changes the object being measured. Subsets are order-preserving
 * prefixes: the first <i>n</i> sequences in file order, and for the length axis
 * the first <i>l</i> positions of every sequence. The growth ratio between
 * consecutive points is reported next to the raw counts, because a table of
 * absolute numbers leaves the reader to divide, and the ratio is the claim.
 */
public final class RunScalability {

    private record Point(String axis, String label, QDatabase db, long size) {
    }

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

        QDatabase full = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = parsed.getInt("k", 50);
        config.maxPatternLength = parsed.getInt("max-pattern-length", 4);

        List<Point> points = new ArrayList<>();
        // Database-size axis. Skipped on a single-sequence database rather than
        // reported as one degenerate point: a "scalability in the number of
        // sequences" row measured at n = 1 is not a weak result, it is no result,
        // and the summary says which axis was skipped and why.
        if (full.size() >= 4) {
            for (double fraction : new double[] {0.25, 0.5, 0.75, 1.0}) {
                int n = Math.max(1, (int) Math.round(fraction * full.size()));
                points.add(new Point("sequence_count", "n=" + n, prefixOfSequences(full, n), n));
            }
        }
        // Sequence-length axis, defined on the shortest sequence so that every
        // sequence really is truncated at each point.
        int shortest = full.sequences().stream().mapToInt(QSequence::length).min().orElse(0);
        if (shortest >= 8) {
            for (double fraction : new double[] {0.25, 0.5, 0.75, 1.0}) {
                int l = Math.max(2, (int) Math.round(fraction * shortest));
                points.add(new Point("sequence_length", "len=" + l, truncate(full, l), l));
            }
        }

        RunMetadata metadata = RunMetadata.create("scalability", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("subsetting", "order-preserving prefixes; never random samples");
        metadata.put("sequence_count_axis", full.size() >= 4 ? "run" : "SKIPPED: fewer than 4 sequences");
        metadata.put("sequence_length_axis",
                shortest >= 8 ? "run" : "SKIPPED: shortest sequence under 8 positions");
        metadata.put("measures",
                "work counts are machine-invariant; wall time is a FEASIBILITY PROBE");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        if (points.isEmpty()) {
            System.out.println("No axis can run on this dataset: "
                    + full.size() + " sequences, shortest " + shortest + " positions.");
            System.out.println("This is a vacuous result and is reported as such, not as a row of zeros.");
            return;
        }
        System.out.printf("%-16s %-10s %12s %14s %14s %12s%n",
                "axis", "point", "candidates", "occurrences", "selector calls", "ms (probe)");

        TimingProtocol protocol = TimingProtocol.standard();

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            String previousAxis = null;
            long previousCandidates = 0;
            long previousSize = 0;
            for (Point point : points) {
                Counters counters = new Counters();
                PhaseTimer timer = new PhaseTimer();
                TimingProtocol.Measured<String> measured = protocol.measure(
                        () -> new IuooMiner(point.db(), config, new Counters(), new PhaseTimer())
                                .mine().checksum(),
                        checksum -> checksum);
                // Counted once outside the timed repetitions: accumulating counters
                // across repetitions would multiply every work count by the
                // repetition number, and the row would silently describe a
                // database several times larger than the one named in it.
                new IuooMiner(point.db(), config, counters, timer).mine();
                Map<String, Object> work = counters.asRow();

                long candidates = ((Number) work.get("candidates_generated")).longValue();
                boolean sameAxis = point.axis().equals(previousAxis);
                double workRatio = sameAxis && previousCandidates > 0
                        ? (double) candidates / previousCandidates : Double.NaN;
                double sizeRatio = sameAxis && previousSize > 0
                        ? (double) point.size() / previousSize : Double.NaN;

                System.out.printf("%-16s %-10s %12d %14s %14s %12.1f%n",
                        point.axis(), point.label(), candidates,
                        work.get("occurrences_enumerated"), work.get("selector_calls"),
                        measured.meanMillis());

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("axis", point.axis());
                configuration.put("point", point.label());
                configuration.put("axis_size", point.size());
                configuration.put("k", config.k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", config.maxPatternLength);

                Map<String, Object> row = new LinkedHashMap<>(work);
                row.put("sequences_in_subset", point.db().size());
                row.put("positions_in_subset",
                        point.db().sequences().stream().mapToLong(QSequence::length).sum());
                // The ratio pair is the claim: work grows this much when the input
                // grows that much. Both are recorded so the reader is not left to
                // divide, and NaN at the first point of an axis is honest — there
                // is no previous point to divide by.
                row.put("candidate_growth_ratio", workRatio);
                row.put("input_growth_ratio", sizeRatio);
                row.put("wall_ms_probe", measured.meanMillis());
                row.put("wall_sd_ms_probe", measured.sdMillis());
                row.put("repetitions", measured.repetitions());
                row.put("checksum", measured.value());

                out.writeRow(configuration, Map.of(
                                "alphabet_size", point.db().characteristics().alphabetSize()),
                        row, Map.of("machine_invariant", false,
                                "work_counts_machine_invariant", true,
                                "timing_class", "feasibility-probe"));

                previousAxis = point.axis();
                previousCandidates = candidates;
                previousSize = point.size();
            }
        }
        System.out.println();
        System.out.println("Work counts are machine-invariant; the ms column is a PROBE.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private static QDatabase prefixOfSequences(QDatabase db, int n) {
        return new QDatabase(db.name() + "-n" + n,
                new ArrayList<>(db.sequences().subList(0, Math.min(n, db.size()))),
                externalUtilityOf(db));
    }

    private static QDatabase truncate(QDatabase db, int length) {
        List<QSequence> cut = new ArrayList<>(db.size());
        for (QSequence s : db.sequences()) {
            int l = Math.min(length, s.length());
            int[] items = new int[l];
            double[] quantities = new double[l];
            for (int i = 0; i < l; i++) {
                items[i] = s.itemAt(i);
                quantities[i] = s.quantityAt(i);
            }
            cut.add(new QSequence(s.sequenceId(), items, quantities));
        }
        return new QDatabase(db.name() + "-len" + length, cut, externalUtilityOf(db));
    }

    private static Map<Integer, Double> externalUtilityOf(QDatabase db) {
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (QSequence s : db.sequences()) {
            for (int item : s.itemsView()) {
                external.put(item, db.externalUtility(item));
            }
        }
        return external;
    }

    private RunScalability() {
    }
}
