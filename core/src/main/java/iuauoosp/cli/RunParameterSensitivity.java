// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Does any conclusion of this paper depend on a parameter choice?
 *
 * <h2>One axis at a time, against one reference</h2>
 *
 * <p>Every row moves exactly one parameter away from a reference configuration
 * and reports how far the answer moved. A full grid would answer a different
 * question — which combination is best — and would not say which single choice a
 * conclusion is resting on. That attribution is the whole point: a result that
 * survives k but not span-max has a different weakness from one that survives
 * span-max but not k, and a grid reports both as "sensitive".
 *
 * <h2>What is measured, and why none of it is a running time</h2>
 *
 * <p>The columns are top-k set overlap, rank correlation and average-utility
 * error against the reference. All three are properties of the answer, so they
 * are machine-invariant and re-citable without re-measurement. Parameter
 * sensitivity of <em>running time</em> is a different scenario and would have to
 * be a probe; mixing the two into one table is how a machine-invariant column
 * ends up quoted with a probe's caveat, or worse, without one.
 *
 * <h2>The row that must read 1.0000</h2>
 *
 * <p>The first row of every sweep is the reference against itself. It is not
 * decoration: every other row reports a difference, and without a row that
 * changes nothing, a non-zero number cannot be told apart from an artifact of
 * the comparison. {@link RankingComparison#mine} now also self-checks on a fixed
 * tied vector, which is what caught the tau-b denominator bug of 2026-08-11.
 *
 * <h2>What this runner cannot settle</h2>
 *
 * <p>The quantity-variation axis ({@code cv_q}) is not swept here, because
 * changing it means changing the data, not a flag. It is covered by running this
 * same scenario across the {@code tierD} {@code cvq*} and {@code cvb*} families,
 * whose names encode the coefficient. A row here therefore says "insensitive to
 * the parameters of this run", never "insensitive to quantity structure".
 */
public final class RunParameterSensitivity {

    /** One perturbation: a name, the axis it moves, and how it changes the config. */
    private record Axis(String name, String parameter, Object value, Consumer<MinerConfig> apply) {
    }

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        int refK = parsed.getInt("k", 20);
        int refGapMin = parsed.getInt("gap-min", 0);
        int refGapMax = parsed.getInt("gap-max", 2);
        int refSpanMin = parsed.getInt("span-min", 2);
        int refSpanMax = parsed.getInt("span-max", 8);
        int refLength = parsed.getInt("max-pattern-length", 4);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        MinerConfig reference = new MinerConfig();
        reference.constraints = new Constraints(refGapMin, refGapMax, refSpanMin, refSpanMax);
        reference.k = refK;
        reference.maxPatternLength = refLength;

        List<Axis> axes = new ArrayList<>();
        axes.add(new Axis("(reference)", "—", "—", c -> { }));
        for (int k : new int[] {refK / 2, refK * 2, refK * 5}) {
            if (k >= 1 && k != refK) {
                axes.add(new Axis("k=" + k, "k", k, c -> c.k = k));
            }
        }
        for (int g : new int[] {refGapMax - 1, refGapMax + 1, refGapMax + 3}) {
            if (g >= refGapMin) {
                axes.add(new Axis("gap-max=" + g, "gap_max", g,
                        c -> c.constraints = new Constraints(refGapMin, g, refSpanMin, refSpanMax)));
            }
        }
        for (int s : new int[] {refSpanMax - 2, refSpanMax + 2, refSpanMax + 6}) {
            if (s > refSpanMin) {
                axes.add(new Axis("span-max=" + s, "span_max", s,
                        c -> c.constraints = new Constraints(refGapMin, refGapMax, refSpanMin, s)));
            }
        }
        for (int m : new int[] {refLength - 1, refLength + 1}) {
            if (m >= 2) {
                axes.add(new Axis("max-length=" + m, "max_pattern_length", m,
                        c -> c.maxPatternLength = m));
            }
        }

        RunMetadata metadata = RunMetadata.create("parameter-sensitivity", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("design", "one-at-a-time perturbation from one reference configuration");
        metadata.put("reference", String.format(
                "k=%d gap=[%d,%d] span=[%d,%d] max-length=%d",
                refK, refGapMin, refGapMax, refSpanMin, refSpanMax, refLength));
        metadata.put("measures", "answer-set and value distances only; no timing, machine-invariant");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        RankingComparison.Scored base = RankingComparison.mine(db, reference);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("reference: k=%d gap=[%d,%d] span=[%d,%d] max-length=%d  ->  %d patterns%n%n",
                refK, refGapMin, refGapMax, refSpanMin, refSpanMax, refLength, base.ranking().size());
        System.out.printf("%-16s %-18s %9s %9s %12s %11s%n",
                "change", "axis", "jaccard", "tau", "median AU error", "patterns dropped");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Axis axis : axes) {
                MinerConfig config = reference.copy();
                axis.apply().accept(config);
                RankingComparison.Scored arm = RankingComparison.mine(db, config);
                RankingComparison.Result result = RankingComparison.compare(base, arm);

                // Compared over the SMALLER of the two top-k sizes, because moving
                // k itself changes how many patterns there are to lose. Without
                // that, the k/2 row would report half the reference as "dropped"
                // when nothing was dropped at all — the arm was simply asked for
                // fewer patterns.
                int comparable = Math.min(base.ranking().size(), arm.ranking().size());
                long dropped = base.ranking().stream().limit(comparable)
                        .filter(p -> !arm.patterns().contains(p)).count();

                System.out.printf("%-16s %-18s %9.4f %9.4f %12.4f %5d/%-5d%n",
                        axis.name(), axis.parameter(), result.jaccard(), result.kendallTauB(),
                        result.errorMedian(), dropped, comparable);

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("perturbation", axis.name());
                configuration.put("axis", axis.parameter());
                configuration.put("axis_value", axis.value());
                configuration.put("reference_k", refK);
                configuration.put("reference_gap_min", refGapMin);
                configuration.put("reference_gap_max", refGapMax);
                configuration.put("reference_span_min", refSpanMin);
                configuration.put("reference_span_max", refSpanMax);
                configuration.put("reference_max_pattern_length", refLength);

                Map<String, Object> measured = new LinkedHashMap<>(result.asRow());
                // On the k axis jaccard is structurally below 1 — the two sets have
                // different sizes by construction, so their union is larger than
                // either — and reading it as sensitivity would report the k/2 row
                // as a 50% disagreement when nothing disagreed. The column that
                // means something on every axis is reference_patterns_dropped.
                measured.put("jaccard_is_meaningful_on_this_axis", !"k".equals(axis.parameter()));
                measured.put("comparable_patterns", comparable);
                measured.put("reference_patterns_dropped", dropped);
                measured.put("reference_ranking_size", base.ranking().size());
                measured.put("arm_ranking_size", arm.ranking().size());
                measured.put("is_identity_control", "—".equals(axis.parameter()));

                out.writeRow(configuration, Map.of(
                                "sequence_count", db.size(),
                                "alphabet_size", db.characteristics().alphabetSize(),
                                "quantity_cv", db.characteristics().quantityCv()),
                        measured, Map.of("machine_invariant", true));
            }
        }
        System.out.println();
        System.out.println("No timing here: timing sensitivity is a separate scenario and is a probe.");
        System.out.println("The cv_q axis cannot be swept with a flag; re-run this scenario on the synthetic "
                + "cvq*/cvb*.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private RunParameterSensitivity() {
    }
}
