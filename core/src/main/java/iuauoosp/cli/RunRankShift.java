// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.compare.RankingComparison;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Going backwards from the data: which patterns move in the ranking when
 * internal utility is switched on, and what distinguishes them.
 *
 * <h2>Why this exists</h2>
 *
 * <p>Six dataset-level explanations for the {@code OnlineRetail} / {@code Yoochoose}
 * split have been measured and rejected: item-frequency uniformity, within-item cv,
 * sequence length, alphabet size, cv underestimation on sparse items, and item
 * sparsity. Three synthetic ladders (cv, length, alphabet) each produce large
 * effects and none predicts the sign of the difference between those two datasets.
 *
 * <p>At that point another guessed axis is the most expensive way to search. This
 * runner inverts the question: instead of asking which <em>dataset</em> property
 * predicts the aggregate rank agreement, it asks which <em>pattern</em> property
 * predicts how far that individual pattern moved. The axis is then named from the
 * data rather than proposed and tested.
 *
 * <h2>What it measures, and from what</h2>
 *
 * <p>Every per-pattern quantity is recomputed from its definition through
 * {@link OccurrenceEnumerator} and {@link WmnosWindowDP}, never read back from the
 * miner's internal state. A checker that reports the number the caller already
 * believes cannot fail, so it verifies nothing.
 *
 * <p>The candidate lever is <b>local roughness</b>: the spread of
 * {@code omega(o) = ou(o) / U(P)} across the occurrences of one pattern. A project
 * note from an earlier round already suspected that the global within-item cv is
 * the wrong statistic and that roughness at the pattern span is the right one; that
 * hypothesis is testable exactly here and nowhere at dataset level.
 */
public final class RunRankShift {

    /** One pattern, with everything recomputed from definitions. */
    private record Row(Pattern pattern, int rankWithQuantity, int rankFlat,
                       int displacement, double scoreWithQuantity, double scoreFlat,
                       int length, double bigU, long occurrences, long selected,
                       int support, double omegaMin, double omegaMax,
                       double omegaMean, double localRoughness) {
    }

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));
        int k = parsed.getInt("k", 40);
        int maxPatternLength = parsed.getInt("max-pattern-length", 3);

        // Two arms built exactly as an earlier scenario builds them, so the ranking being dissected
        // is the same ranking an earlier scenario reports an aggregate tau for.
        QDatabase withQuantities = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        QDatabase externalOnly = DatabaseLoader.withQuantitiesForcedToOne(withQuantities);

        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = k;
        config.maxPatternLength = maxPatternLength;
        RankingComparison.Scored withQ = RankingComparison.mine(withQuantities, config);

        MinerConfig flatConfig = config.copy();
        flatConfig.quantitiesForcedToOne = true;
        RankingComparison.Scored flat = RankingComparison.mine(externalOnly, flatConfig);

        Set<Pattern> union = new LinkedHashSet<>(withQ.patterns());
        union.addAll(flat.patterns());

        List<Pattern> byQuantity = rankedUnion(union, withQ);
        List<Pattern> byFlat = rankedUnion(union, flat);

        PositionDictionary dictionary = PositionDictionary.build(withQuantities);
        List<Row> rows = new ArrayList<>(union.size());
        for (Pattern p : union) {
            int rq = byQuantity.indexOf(p);
            int rf = byFlat.indexOf(p);
            rows.add(describe(p, rq, rf, withQ, flat, withQuantities, dictionary, constraints));
        }

        RunMetadata metadata = RunMetadata.create("rank-shift", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("measurement_class", "data property; machine-invariant");
        metadata.put("question", "which PATTERN property predicts rank displacement");
        metadata.put("recomputed_from", "OccurrenceEnumerator + WmnosWindowDP, not miner state");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());

        // Spearman of displacement against each candidate pattern property. The
        // point of the run is which of these is largest, so all are reported —
        // reporting only the winner would hide a tie.
        double[] disp = rows.stream().mapToDouble(Row::displacement).toArray();
        Map<String, double[]> candidates = new LinkedHashMap<>();
        candidates.put("local_roughness", rows.stream().mapToDouble(Row::localRoughness).toArray());
        candidates.put("omega_spread", rows.stream().mapToDouble(r -> r.omegaMax() - r.omegaMin()).toArray());
        candidates.put("occurrence_redundancy",
                rows.stream().mapToDouble(r -> r.selected() == 0 ? 0 : (double) r.occurrences() / r.selected()).toArray());
        candidates.put("occurrences", rows.stream().mapToDouble(Row::occurrences).toArray());
        candidates.put("support", rows.stream().mapToDouble(Row::support).toArray());
        candidates.put("pattern_length", rows.stream().mapToDouble(Row::length).toArray());
        candidates.put("base_utility", rows.stream().mapToDouble(Row::bigU).toArray());

        System.out.printf("%-24s %12s%n", "pattern property", "spearman");
        Map<String, Object> correlations = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : candidates.entrySet()) {
            double rho = spearman(disp, e.getValue());
            correlations.put("spearman_disp_vs_" + e.getKey(), rho);
            System.out.printf("%-24s %12.4f%n", e.getKey(), rho);
        }

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Row r : rows) {
                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("pattern", describePattern(r.pattern()));
                Map<String, Object> properties = new LinkedHashMap<>();
                properties.put("rank_with_quantity", r.rankWithQuantity());
                properties.put("rank_flat", r.rankFlat());
                properties.put("displacement", r.displacement());
                properties.put("score_with_quantity", r.scoreWithQuantity());
                properties.put("score_flat", r.scoreFlat());
                properties.put("pattern_length", r.length());
                properties.put("base_utility", r.bigU());
                properties.put("occurrences", r.occurrences());
                properties.put("selected_cardinality", r.selected());
                properties.put("support", r.support());
                properties.put("omega_min", r.omegaMin());
                properties.put("omega_max", r.omegaMax());
                properties.put("omega_mean", r.omegaMean());
                properties.put("local_roughness", r.localRoughness());
                // No clock is read anywhere in this runner: every column is a
                // rank, a recomputed occurrence statistic, or a correlation over
                // them. The same code on the same data gives the same row on any
                // machine, so these numbers may be replicated rather than only
                // cited.
                out.writeRow(configuration, properties, correlations,
                        Map.of("machine_invariant", true));
            }
        }
        System.out.println("patterns=" + rows.size() + "  artifact=" + runDir);
    }

    private static List<Pattern> rankedUnion(Set<Pattern> union, RankingComparison.Scored scored) {
        List<Pattern> ordered = new ArrayList<>(union);
        // Ties broken by the pattern's own order so that both arms break them the
        // same way; otherwise a tie would register as a displacement that no
        // change in the model produced.
        ordered.sort(Comparator.comparingDouble((Pattern p) -> -scored.scoreOf(p)).thenComparing(p -> p));
        return ordered;
    }

    private static Row describe(Pattern p, int rankQ, int rankFlat,
                                RankingComparison.Scored withQ, RankingComparison.Scored flat,
                                QDatabase db, PositionDictionary dictionary, Constraints constraints) {
        double bigU = 0;
        for (int j = 0; j < p.length(); j++) {
            bigU += db.externalUtility(p.itemAt(j));
        }
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        WmnosWindowDP solver = new WmnosWindowDP(constraints);

        long occurrences = 0;
        long selected = 0;
        int support = 0;
        double omegaMin = Double.POSITIVE_INFINITY;
        double omegaMax = 0;
        double sum = 0;
        double sumSquares = 0;
        for (QSequence sequence : db.sequences()) {
            List<Occurrence> occ = enumerator.enumerate(p, sequence);
            if (occ.isEmpty()) {
                continue;
            }
            support++;
            occurrences += occ.size();
            SelectionResult sel = solver.select(occ, false);
            selected += sel.selectedCount();
            if (bigU > 0) {
                for (Occurrence o : occ) {
                    double omega = o.utility() / bigU;
                    omegaMin = Math.min(omegaMin, omega);
                    omegaMax = Math.max(omegaMax, omega);
                    sum += omega;
                    sumSquares += omega * omega;
                }
            }
        }
        double mean = occurrences == 0 ? 0 : sum / occurrences;
        // Population standard deviation over the pattern's own occurrences. This is
        // the LOCAL statistic; the dataset-level within-item cv averages over items
        // and cannot see it.
        double variance = occurrences == 0 ? 0 : Math.max(0, sumSquares / occurrences - mean * mean);
        double roughness = mean > 0 ? Math.sqrt(variance) / mean : 0;
        if (occurrences == 0) {
            omegaMin = 0;
        }
        return new Row(p, rankQ, rankFlat, Math.abs(rankQ - rankFlat),
                withQ.scoreOf(p), flat.scoreOf(p), p.length(), bigU,
                occurrences, selected, support, omegaMin, omegaMax, mean, roughness);
    }

    private static String describePattern(Pattern p) {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < p.length(); j++) {
            if (j > 0) {
                sb.append('-');
            }
            sb.append(p.itemAt(j));
        }
        return sb.toString();
    }

    /** Spearman with mid-ranks for ties; NaN when either vector is constant. */
    static double spearman(double[] x, double[] y) {
        if (x.length != y.length || x.length < 2) {
            return Double.NaN;
        }
        double[] rx = midRanks(x);
        double[] ry = midRanks(y);
        double mx = 0;
        double my = 0;
        for (int i = 0; i < rx.length; i++) {
            mx += rx[i];
            my += ry[i];
        }
        mx /= rx.length;
        my /= ry.length;
        double num = 0;
        double dx = 0;
        double dy = 0;
        for (int i = 0; i < rx.length; i++) {
            num += (rx[i] - mx) * (ry[i] - my);
            dx += (rx[i] - mx) * (rx[i] - mx);
            dy += (ry[i] - my) * (ry[i] - my);
        }
        double den = Math.sqrt(dx * dy);
        return den == 0 ? Double.NaN : num / den;
    }

    private static double[] midRanks(double[] v) {
        Integer[] order = new Integer[v.length];
        for (int i = 0; i < v.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> v[i]));
        double[] ranks = new double[v.length];
        int i = 0;
        while (i < order.length) {
            int j = i;
            while (j + 1 < order.length && v[order[j + 1]] == v[order[i]]) {
                j++;
            }
            double mid = (i + j) / 2.0;
            for (int t = i; t <= j; t++) {
                ranks[order[t]] = mid;
            }
            i = j + 1;
        }
        return ranks;
    }

    private RunRankShift() {
    }
}
