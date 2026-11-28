// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.ExactSelectionPolicy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The part of the dataset characteristics table that needs the real
 * occurrence enumerator.
 *
 * <p>That table asks for the mean number of occurrences per length-two and
 * length-three candidate, and calls it the quantity that explains why the method
 * is strong on one dataset and weak on another. Computing it means enumerating
 * under the real gap and span constraints, so it is done with the enumerator the
 * miner uses rather than re-derived in the analysis layer — a second enumerator
 * would be a second place for the two to drift, and the number would then
 * describe the analysis script instead of the search.
 *
 * <p>Everything else in the table — sequence counts, lengths, alphabet, repeat
 * frequency, and the two coefficients of variation — already has an instrument
 * in {@code tools/}: {@code dataset_regime.py} for the counts, lengths, alphabet and
 * repeat frequency, {@code emit_quantity_structure.py} for the two coefficients of
 * variation. It is left there for the same reason.
 *
 * <p>Candidates are sampled rather than enumerated exhaustively: a
 * sixteen-thousand-symbol alphabet has 2.6e8 length-two patterns, and the mean
 * over a large random sample answers the question the table asks. The sample
 * size travels into the row so the figure is never read as exhaustive.
 *
 * <p>The sample is drawn <b>from the data, not from the alphabet</b>. Drawing
 * items uniformly gave 0.00 on both large-alphabet datasets, and that number is
 * true but useless: a uniformly random pair of sixteen thousand items essentially
 * never co-occurs inside a span-eight window, so the sample described patterns
 * the search never generates. The miner only extends by items its carrier can
 * reach, so the population that matters is candidates with at least one
 * occurrence. Each sampled candidate is therefore read off a real position tuple
 * in a real sequence, which draws candidates in proportion to how the data
 * actually presents them.
 */
public final class RunDatasetTable {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path outputDir = Path.of(parsed.get("out", "results"));
        int sampleSize = parsed.getInt("candidate-sample", 400);
        long seed = Long.parseLong(parsed.get("seed", "20260808"));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));

        int maxPatternLength = parsed.getInt("max-pattern-length", 4);
        // Two ways in, because two callers need different shapes. The batch form
        // --datasets name=base,name=base walks a whole family in one process,
        // which is how the characteristics table was first built. The single form
        // --sequences/--utilities/--dataset is what run.sh dispatches, and every
        // other runner here speaks it; without it this class cannot be reached
        // through the dispatch table at all, which is why it sat unregistered.
        List<String> specs = new ArrayList<>();
        String batch = parsed.get("datasets", "");
        if (!batch.isEmpty()) {
            for (String token : batch.split(",")) {
                specs.add(token.trim());
            }
        } else {
            String sequences = parsed.require("sequences");
            if (!sequences.endsWith(".seq")) {
                throw new IllegalArgumentException(
                        "--sequences must name a .seq file so the .util beside it can be "
                        + "found; got " + sequences);
            }
            String base = sequences.substring(0, sequences.length() - ".seq".length());
            specs.add(parsed.get("dataset", Path.of(base).getFileName().toString())
                    + "=" + base);
        }

        // Named for what it measures. The old id was a draft table number of the
        // paper, which dies the moment the paper renumbers and which carried that
        // number into every artifact this runner wrote. Artifacts already written
        // keep the old id: renaming them would break the audit trail.
        RunMetadata metadata = RunMetadata.create("dataset-profile", parsed.get("label", ""));
        metadata.put("candidate_sample", sampleSize);
        metadata.put("seed", seed);
        metadata.put("constraints", "gap[" + constraints.gapMin() + "," + constraints.gapMax()
                + "] span[" + constraints.spanMin() + "," + constraints.spanMax() + "]");
        metadata.put("measures", "occurrences per length-2 and length-3 candidate; machine-invariant");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%-16s %9s %11s %9s %12s %12s %10s %10s %10s%n",
                "dataset", "seqs", "positions", "alphabet", "avg_len", "max_len",
                "occ/m=2", "occ/m=3", "roughness");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (String spec : specs) {
                // "name=path/to/base" — the .seq and .util suffixes are implied.
                String name = spec.substring(0, spec.indexOf('='));
                String base = spec.substring(spec.indexOf('=') + 1);
                QDatabase db = DatabaseLoader.load(name, Path.of(base + ".seq"), Path.of(base + ".util"));

                QDatabase.Characteristics c = db.characteristics();
                int span = ExactSelectionPolicy.spanFor(
                        maxPatternLength, constraints.gapMax(), constraints.spanMax());
                PositionDictionary dictionary = PositionDictionary.build(db);
                int[] alphabet = alphabetOf(db);

                double occ2 = meanOccurrences(db, dictionary, constraints, alphabet, 2, sampleSize, seed);
                double occ3 = meanOccurrences(db, dictionary, constraints, alphabet, 3, sampleSize, seed);

                double roughness = ExactSelectionPolicy.localRoughness(db, span);
                System.out.printf("%-16s %9d %11d %9d %12.2f %12d %10.2f %10.2f %10.4f%n",
                        name, c.sequenceCount(), c.totalLength(), c.alphabetSize(),
                        c.avgLength(), c.maxLength(), occ2, occ3, roughness);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", name);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("candidate_sample", sampleSize);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("sequences", c.sequenceCount());
                measured.put("total_positions", c.totalLength());
                measured.put("avg_length", c.avgLength());
                measured.put("max_length", c.maxLength());
                measured.put("alphabet_size", c.alphabetSize());
                measured.put("quantity_mean", c.quantityMean());
                measured.put("quantity_cv_pooled", c.quantityCv());
                // The roughness the selection policy itself adjudicates on. Taken
                // from that class rather than recomputed here: a second copy of
                // this definition already existed once in an analysis script and
                // disagreed with this one on BMS1, and the table then described
                // the script instead of the policy.
                measured.put("local_roughness", roughness);
                measured.put("roughness_span", span);
                measured.put("occurrences_per_length2_candidate", occ2);
                measured.put("occurrences_per_length3_candidate", occ3);

                out.writeRow(configuration, Map.of("source", RunMetadata.portable(Path.of(base))),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * Mean occurrence count over randomly sampled candidates of one length.
     *
     * <p>Candidates are drawn from items that actually appear, so the sample is
     * not dominated by patterns no sequence can match. Averaging over all sampled
     * candidates including the empty ones is deliberate: the question is the load
     * a candidate places on the selector, and a candidate with no occurrences
     * places none.
     */
    private static double meanOccurrences(QDatabase db, PositionDictionary dictionary,
                                          Constraints constraints, int[] alphabet,
                                          int length, int sampleSize, long seed) {
        if (alphabet.length == 0) {
            return 0;
        }
        Random random = new Random(seed + length);
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        List<QSequence> usable = new ArrayList<>();
        for (QSequence s : db.sequences()) {
            if (s.length() >= length) {
                usable.add(s);
            }
        }
        if (usable.isEmpty()) {
            return 0;
        }
        long total = 0;
        int drawn = 0;
        int attempts = 0;
        while (drawn < sampleSize && attempts < sampleSize * 50L) {
            attempts++;
            int[] items = sampleFromData(random, usable, constraints, length);
            if (items == null) {
                continue;
            }
            drawn++;
            Pattern pattern = new Pattern(items);
            for (QSequence sequence : db.sequences()) {
                total += enumerator.enumerate(pattern, sequence).size();
            }
        }
        return drawn == 0 ? 0 : (double) total / drawn;
    }

    /**
     * A candidate read off a real position tuple: pick a sequence, a start, then
     * walk forward drawing each next position inside the gap window while the
     * span still allows it. Returns null when the draw runs out of room, which
     * the caller retries.
     */
    private static int[] sampleFromData(Random random, List<QSequence> usable,
                                        Constraints constraints, int length) {
        QSequence sequence = usable.get(random.nextInt(usable.size()));
        int start = random.nextInt(sequence.length());
        int[] items = new int[length];
        items[0] = sequence.itemAt(start);
        int position = start;
        for (int j = 1; j < length; j++) {
            int lowest = position + 1 + constraints.gapMin();
            int highest = Math.min(position + 1 + constraints.gapMax(),
                    Math.min(sequence.length() - 1, start + constraints.spanMax() - 1));
            if (lowest > highest) {
                return null;
            }
            position = lowest + random.nextInt(highest - lowest + 1);
            items[j] = sequence.itemAt(position);
        }
        return position - start + 1 >= constraints.spanMin() ? items : null;
    }

    private static int[] alphabetOf(QDatabase db) {
        java.util.TreeSet<Integer> items = new java.util.TreeSet<>();
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                items.add(s.itemAt(p));
            }
        }
        int[] out = new int[items.size()];
        int i = 0;
        for (int item : items) {
            out[i++] = item;
        }
        return out;
    }

    private RunDatasetTable() {
    }
}
