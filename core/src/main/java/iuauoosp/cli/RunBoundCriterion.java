// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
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
import iuauoosp.occurrence.OccurrenceEnumerator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Is the a priori bound usable, or true-but-empty?
 *
 * <p>The bound states, for every pattern P with n_P occurrences,
 *
 * <pre>   | mu_P / mu_q  -  1 |  &lt;=  c * sqrt( Wmax(P) * T / n_P )   </pre>
 *
 * where c is the GLOBAL coefficient of variation of internal utility, T the number
 * of positions in the database, and Wmax(P) the largest total weight any single
 * position receives across all occurrences of P.
 *
 * <h2>Why this run decides the theorem's fate</h2>
 *
 * <p>An earlier part of the same document proves an item-level bound that is
 * <em>true on all 250 patterns tested and decides zero pairs</em>. The failure was
 * not an error in the algebra; the bound simply never bit. So the question here
 * is not "does the inequality hold" — that was already checked on 60 000
 * synthetic cases with a fault-injection control — but "is the right-hand side
 * smaller than one on real data". If {@code Wmax(P) * T / n_P} is of order n_P,
 * the factor exceeds one, the bound permits mu_P to be anything, and the bound
 * joins the item-level bound as true-but-empty.
 *
 * <p>Both numbers are therefore reported with their denominator: how many patterns
 * were checked, and on how many the bound is below one. A bound that holds on
 * zero comparable cases is unverified, not passed.
 */
public final class RunBoundCriterion {

    private record Row(String pattern, int length, long occurrences, double weightMax,
                       double factor, double bound, double actual, boolean holds,
                       boolean usable, double tightness,
                       double sigmaPart, double kappa, boolean exactHolds) {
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

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        // Global quantity statistics: one linear pass, which is the whole point of
        // the criterion. Recomputed here rather than read from any earlier artifact.
        long positions = 0;
        double sum = 0;
        double sumSquares = 0;
        for (QSequence s : db.sequences()) {
            for (int t = 0; t < s.length(); t++) {
                double q = s.quantityAt(t);
                positions++;
                sum += q;
                sumSquares += q * q;
            }
        }
        double muQ = sum / positions;
        double varQ = Math.max(0, sumSquares / positions - muQ * muQ);
        double sigmaQ = Math.sqrt(varQ);
        double c = muQ > 0 ? sigmaQ / muQ : 0;

        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = k;
        config.maxPatternLength = maxPatternLength;
        RankingComparison.Scored scored = RankingComparison.mine(db, config);

        PositionDictionary dictionary = PositionDictionary.build(db);
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());

        List<Row> rows = new ArrayList<>();
        for (Pattern p : scored.ranking()) {
            double bigU = 0;
            for (int j = 0; j < p.length(); j++) {
                bigU += db.externalUtility(p.itemAt(j));
            }
            if (bigU <= 0) {
                continue;
            }
            // Wmax needs a database-wide position key, so sequence id is folded in.
            Map<Long, Double> weightAt = new HashMap<>();
            long nP = 0;
            double omegaSum = 0;
            for (QSequence s : db.sequences()) {
                List<Occurrence> occ = enumerator.enumerate(p, s);
                for (Occurrence o : occ) {
                    nP++;
                    omegaSum += o.utility() / bigU;
                    int[] pos = o.positions();
                    for (int j = 0; j < pos.length; j++) {
                        double w = db.externalUtility(p.itemAt(j)) / bigU;
                        long key = ((long) s.sequenceId() << 32) | (pos[j] & 0xffffffffL);
                        weightAt.merge(key, w, Double::sum);
                    }
                }
            }
            if (nP == 0) {
                continue;
            }
            double weightMax = 0;
            for (double w : weightAt.values()) {
                weightMax = Math.max(weightMax, w);
            }
            // sigma_part(P): the standard deviation of quantity under the PARTICIPATION
            // WEIGHTS, that is sqrt(E_pi[(q - mu_q)^2]) with pi(t) = W_P(t)/n_P. This is
            // the TIGHT form of | mu_P - mu_q | <= sigma_part(P), with no worst-case
            // factor in it. kappa = sigma_part / sigma_q is the PARTICIPATION
            // AMPLIFICATION FACTOR — the only quantity left that decides whether the
            // criterion is usable, and it has to be MEASURED rather than bounded: the
            // density ratio T*Wmax/n_P was checked to be ATTAINED, so every
            // deterministic bound falls back on the same factor of 38-40 measured in
            // the earlier run.
            double sigmaPartSq = 0;
            for (Map.Entry<Long, Double> e : weightAt.entrySet()) {
                int sid = (int) (e.getKey() >>> 32);
                int pos = (int) (e.getKey() & 0xffffffffL);
                double d = db.sequences().get(sid).quantityAt(pos) - muQ;
                sigmaPartSq += (e.getValue() / nP) * d * d;
            }
            double sigmaPart = Math.sqrt(Math.max(0, sigmaPartSq));
            double muP = omegaSum / nP;
            double factor = Math.sqrt(weightMax * (double) positions / nP);
            double bound = c * factor;
            double actual = muQ > 0 ? Math.abs(muP / muQ - 1.0) : 0;
            double kappa = sigmaQ > 0 ? sigmaPart / sigmaQ : Double.NaN;
            rows.add(new Row(describe(p), p.length(), nP, weightMax, factor, bound, actual,
                    actual <= bound + 1e-9, bound < 1.0, bound > 0 ? actual / bound : Double.NaN,
                    sigmaPart, kappa,
                    Math.abs(muP - muQ) <= sigmaPart + 1e-9 * Math.max(1, Math.abs(muQ))));
        }

        long checked = rows.size();
        long violations = rows.stream().filter(r -> !r.holds()).count();
        long usable = rows.stream().filter(Row::usable).count();
        double medianBound = median(rows.stream().mapToDouble(Row::bound).toArray());
        double medianFactor = median(rows.stream().mapToDouble(Row::factor).toArray());
        double medianTightness = median(rows.stream().filter(r -> !Double.isNaN(r.tightness()))
                .mapToDouble(Row::tightness).toArray());
        long exactViolations = rows.stream().filter(r -> !r.exactHolds()).count();
        double[] kappas = rows.stream().filter(r -> !Double.isNaN(r.kappa()))
                .mapToDouble(Row::kappa).toArray();
        double medianKappa = median(kappas);
        double maxKappa = kappas.length == 0 ? Double.NaN
                : java.util.Arrays.stream(kappas).max().getAsDouble();

        RunMetadata metadata = RunMetadata.create("bound-criterion", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("proposition", "a priori bound on the quantity factor");
        metadata.put("measurement_class", "data property; machine-invariant");
        metadata.put("recomputed_from", "OccurrenceEnumerator; global stats by one pass");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("dataset=%s  T=%d  mu_q=%.4f  sigma_q=%.4f  c=%.4f%n",
                datasetName, positions, muQ, sigmaQ, c);
        // The denominator is printed with every count, because "0 violations" over
        // zero comparable patterns is unverified rather than passed.
        System.out.printf("patterns checked          : %d%n", checked);
        System.out.printf("bound violations     : %d / %d%n", violations, checked);
        System.out.printf("bound < 1 (usable)        : %d / %d%n", usable, checked);
        System.out.printf("median factor sqrt(Wmax*T/n_P) : %.4f%n", medianFactor);
        System.out.printf("median bound c*factor          : %.4f%n", medianBound);
        System.out.printf("median tightness actual/bound  : %.6f%n", medianTightness);
        // The tight form, and the participation amplification factor. The maximum is
        // printed alongside the median, because an upper bound needs the MAXIMUM --
        // the median is the WRONG KIND of statistic for this.
        System.out.printf("tight form |mu_P-mu_q| <= sigma_part violations : %d / %d%n",
                exactViolations, checked);
        System.out.printf("kappa = sigma_part/sigma_q : median %.4f   MAX %.4f%n",
                medianKappa, maxKappa);

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Row r : rows) {
                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("pattern", r.pattern());
                Map<String, Object> properties = new LinkedHashMap<>();
                properties.put("pattern_length", r.length());
                properties.put("occurrences", r.occurrences());
                properties.put("weight_max", r.weightMax());
                properties.put("factor", r.factor());
                properties.put("bound", r.bound());
                properties.put("actual_relative_deviation", r.actual());
                properties.put("holds", r.holds());
                properties.put("bound_below_one", r.usable());
                properties.put("tightness", r.tightness());
                properties.put("sigma_part", r.sigmaPart());
                properties.put("kappa_participation", r.kappa());
                properties.put("exact_form_holds", r.exactHolds());
                Map<String, Object> globals = new LinkedHashMap<>();
                globals.put("positions", positions);
                globals.put("mu_q", muQ);
                globals.put("sigma_q", sigmaQ);
                globals.put("global_cv", c);
                globals.put("patterns_checked", checked);
                globals.put("violations", violations);
                globals.put("usable_count", usable);
                // No clock is read anywhere in this runner: the bound, the
                // deviation it is compared against and the global quantity
                // statistics are all recomputed from their definitions. The
                // verdict on the bound therefore replicates on any machine,
                // which is what lets it be checked rather than believed.
                out.writeRow(configuration, properties, globals,
                        Map.of("machine_invariant", true));
            }
        }
        System.out.println("artifact=" + runDir);
    }

    private static double median(double[] v) {
        if (v.length == 0) {
            return Double.NaN;
        }
        double[] s = v.clone();
        java.util.Arrays.sort(s);
        return s.length % 2 == 1 ? s[s.length / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
    }

    private static String describe(Pattern p) {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < p.length(); j++) {
            if (j > 0) {
                sb.append('-');
            }
            sb.append(p.itemAt(j));
        }
        return sb.toString();
    }

    private RunBoundCriterion() {
    }
}
