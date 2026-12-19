// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Propagation of a relative uncertainty of the measured quantities to average utility (AU)
 * and to the top-k ranking, by Monte Carlo (the propagation-of-distributions approach).
 *
 * <h2>Model</h2>
 * Every quantity q is replaced by q·(1+ε), one independent ε per position, with relative
 * standard deviation u: either a normal truncated at ±3u, or a uniform on ±√3·u (same standard
 * deviation). With u ≤ 0.2 the factor 1+ε stays at or above 0.4, so quantities stay positive and
 * no rounding is applied: the loader stores quantities as real numbers.
 *
 * <h2>What each draw records</h2>
 * <ul>
 *   <li>the realised factor range [r_lo, r_hi] over every position of the database;</li>
 *   <li>the relative change of AU of each of the top-{@code au-set} patterns of the unperturbed
 *       database (the pattern set is fixed from the unperturbed data, so every draw scores the
 *       same patterns);</li>
 *   <li>Jaccard similarity and Kendall tau-b (over the union, as in the existing ranking
 *       comparisons) of the perturbed top-k against the unperturbed top-k. Both lists are exact:
 *       the perturbed database is mined again, and the top-k for every k is the prefix of the
 *       miner's total order (AU descending, then pattern order), so one mining at the largest k
 *       serves every smaller k;</li>
 *   <li>certified pairs: among the fixed patterns, the pairs with AU(P) / AU(P') &gt; r_hi / r_lo.
 *       By the scaling property below their order cannot change; any flip is reported.</li>
 * </ul>
 *
 * <h2>Scaling property (--property-test)</h2>
 * AU of a pattern is, per sequence, a maximum over one-off occurrence sets of a sum of
 * occurrence utilities, each a positive combination of quantities, divided by the pattern length.
 * Hence, if every quantity is multiplied by a factor in [r_lo, r_hi], AU of every pattern is
 * multiplied by a factor in [r_lo, r_hi]. The property test checks this on random small databases
 * for every pattern of both top-k lists, with the miner's own evaluation, and checks the injected
 * fault (one position scaled outside the stated range) is caught.
 *
 * <p>Counts only; no time or memory columns (any machine gives the same values).
 */
public final class RunQuantityUncertainty {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        if (parsed.flag("property-test")) {
            System.exit(propertyTest(parsed.getInt("databases", 1000), parsed.getInt("seed", 20261215),
                    parsed.flag("inject-fault")));
        }
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String dataset = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results-invariant"));
        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));
        int maxLength = parsed.getInt("max-pattern-length", 4);
        List<Integer> ks = ints(parsed.get("k-values", "10,20,50,100"));
        List<Double> rels = doubles(parsed.get("rel-sd", "0.01,0.05,0.10,0.20"));
        List<String> families = List.of(parsed.get("families", "normal,uniform").split(","));
        int draws = parsed.getInt("draws", 200);
        int auSet = parsed.getInt("au-set", 50);
        long seed = Long.parseLong(parsed.get("seed", "20261215"));
        int kMax = ks.stream().mapToInt(Integer::intValue).max().orElseThrow();
        // --cells restricts the run to some (rel-sd, family) cells of the grid while every cell keeps
        // the seed it has in the full grid, so a grid split over several runs draws exactly what one
        // run would. Format: 0.05:normal,0.10:uniform; every entry must name a cell of the grid.
        List<String> cells = new ArrayList<>();
        String cellArg = parsed.get("cells", "");
        if (!cellArg.isBlank()) {
            for (String c : cellArg.split(",")) {
                String[] parts = c.trim().split(":");
                if (parts.length != 2) {
                    throw new IllegalArgumentException("--cells entry is not rel-sd:family: " + c);
                }
                int ri = indexOf(rels, Double.parseDouble(parts[0]));
                int fi = families.stream().map(String::trim).toList().indexOf(parts[1]);
                if (ri < 0 || fi < 0) {
                    throw new IllegalArgumentException("--cells entry is not a cell of the grid: " + c);
                }
                cells.add(ri + ":" + fi);
            }
        }

        QDatabase db = DatabaseLoader.load(dataset, sequenceFile, utilityFile);
        if (parsed.flag("contributions")) {
            contributions(db, dataset, outputDir, constraints, maxLength, kMax, auSet,
                    parsed.get("label", ""), parsed.flag("inject-fault"), parsed.flag("dump-positions"));
            return;
        }
        if (parsed.getInt("bootstrap", 0) > 0) {
            int from = parsed.getInt("bootstrap-from", 0);
            if (from < 0 || from > parsed.getInt("bootstrap", 0)) {
                throw new IllegalArgumentException("--bootstrap-from must lie in [0, --bootstrap]");
            }
            bootstrap(db, dataset, outputDir, constraints, maxLength, ks, from, parsed.getInt("bootstrap", 0), seed,
                    parsed.get("label", ""));
            return;
        }
        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = kMax;
        config.maxPatternLength = maxLength;

        RunMetadata metadata = RunMetadata.create("quantity-uncertainty", parsed.get("label", ""));
        metadata.put("dataset", dataset);
        metadata.put("sequence_file", sequenceFile.getFileName().toString());
        metadata.put("rel_sd", rels.toString());
        metadata.put("families", families.toString());
        metadata.put("cells", cellArg.isBlank() ? "all" : cellArg);
        metadata.put("draws", draws);
        metadata.put("seed", seed);
        metadata.put("seed_scheme", "SplittableRandom(seed + 1_000_003*rel_index + 7_919*family_index + draw)");
        metadata.put("k_values", ks.toString());
        metadata.put("au_set", auSet);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        RankingComparison.Scored ref = RankingComparison.mine(db, config);
        List<Pattern> fixed = ref.ranking().subList(0, Math.min(auSet, ref.ranking().size()));
        double[] au0 = new double[fixed.size()];
        for (int i = 0; i < fixed.size(); i++) {
            au0[i] = ref.scoreOf(fixed.get(i));
        }

        try (PrintWriter drawOut = new PrintWriter(Files.newBufferedWriter(runDir.resolve("draws.csv")));
             PrintWriter auOut = new PrintWriter(Files.newBufferedWriter(runDir.resolve("au_draws.csv")))) {
            StringBuilder head = new StringBuilder(
                    "dataset,rel_sd,family,draw,r_lo,r_hi,certified_pairs,certified_flips,"
                            + "scaling_violations,au_abs_rel_change_max");
            for (int k : ks) {
                head.append(",jaccard_k").append(k).append(",kendall_tau_b_k").append(k);
            }
            drawOut.println(head);
            auOut.println("dataset,rel_sd,family,draw,rank,pattern,au_unperturbed,au_perturbed");
            for (int ri = 0; ri < rels.size(); ri++) {
                for (int fi = 0; fi < families.size(); fi++) {
                    if (!cells.isEmpty() && !cells.contains(ri + ":" + fi)) {
                        continue;
                    }
                    double u = rels.get(ri);
                    String family = families.get(fi).trim();
                    for (int d = 0; d < draws; d++) {
                        SplittableRandom rnd = new SplittableRandom(seed + 1_000_003L * ri + 7_919L * fi + d);
                        double[] range = new double[] {Double.POSITIVE_INFINITY, 0};
                        QDatabase p = perturb(db, u, family, rnd, range, false);
                        RankingComparison.Scored arm = RankingComparison.mine(p, config);
                        double[] au1 = new double[fixed.size()];
                        double maxChange = 0;
                        int violations = 0;
                        for (int i = 0; i < fixed.size(); i++) {
                            au1[i] = arm.scoreOf(fixed.get(i));
                            double ratio = au1[i] / au0[i];
                            maxChange = Math.max(maxChange, Math.abs(ratio - 1));
                            if (ratio < range[0] * (1 - 1e-12) || ratio > range[1] * (1 + 1e-12)) {
                                violations++;
                            }
                            auOut.printf("%s,%s,%s,%d,%d,%s,%s,%s%n", dataset, u, family, d, i + 1,
                                    fixed.get(i).toString().replace(",", ";").replace(" ", ""), au0[i], au1[i]);
                        }
                        long certified = 0;
                        long flips = 0;
                        double cut = range[1] / range[0];
                        for (int i = 0; i < fixed.size(); i++) {
                            for (int j = 0; j < fixed.size(); j++) {
                                if (au0[i] > cut * au0[j]) {
                                    certified++;
                                    if (!(au1[i] > au1[j])) {
                                        flips++;
                                    }
                                }
                            }
                        }
                        StringBuilder row = new StringBuilder();
                        row.append(dataset).append(',').append(u).append(',').append(family).append(',')
                                .append(d).append(',').append(range[0]).append(',').append(range[1])
                                .append(',').append(certified).append(',').append(flips).append(',')
                                .append(violations).append(',').append(maxChange);
                        for (int k : ks) {
                            RankingComparison.Result r = RankingComparison.compare(prefix(ref, k), prefix(arm, k));
                            row.append(',').append(r.jaccard()).append(',').append(r.kendallTauB());
                        }
                        drawOut.println(row);
                        drawOut.flush();
                        auOut.flush();
                        if (violations > 0 || flips > 0) {
                            throw new IllegalStateException("scaling property violated on " + dataset
                                    + " u=" + u + " " + family + " draw " + d + ": " + violations
                                    + " AU ratios outside [r_lo, r_hi], " + flips + " certified pairs flipped");
                        }
                    }
                    System.out.printf("%s u=%.2f %s: %d draws%n", dataset, u, family, draws);
                }
            }
        }
        System.out.println("run_dir=" + runDir);
    }

    /**
     * Sequence bootstrap of the quantities-versus-quantities-forced-to-one comparison (Jaccard and
     * Kendall tau-b over the union, per k, as RunRankingExport computes them): each resample draws
     * the sequences with replacement, mines both models exactly at the largest k, and compares the
     * prefixes. Resample b uses SplittableRandom(seed + b). Resample 0 is the original database and
     * must reproduce the stored point values.
     */
    static void bootstrap(QDatabase db, String dataset, Path outputDir, Constraints constraints, int maxLength,
                          List<Integer> ks, int from, int resamples, long seed, String label) throws Exception {
        int kMax = ks.stream().mapToInt(Integer::intValue).max().orElseThrow();
        RunMetadata metadata = RunMetadata.create("ranking-bootstrap", label);
        metadata.put("dataset", dataset);
        metadata.put("resample_first", from);
        metadata.put("resamples", resamples);
        metadata.put("seed", seed);
        metadata.put("seed_scheme", "resample b draws sequences with SplittableRandom(seed + b); b = 0 is the original");
        metadata.put("k_values", ks.toString());
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(runDir.resolve("bootstrap.csv")))) {
            StringBuilder head = new StringBuilder("dataset,resample");
            for (int k : ks) {
                head.append(",jaccard_k").append(k).append(",kendall_tau_b_k").append(k);
            }
            out.println(head);
            for (int b = from; b <= resamples; b++) {
                QDatabase sample = db;
                if (b > 0) {
                    SplittableRandom rnd = new SplittableRandom(seed + b);
                    List<QSequence> seqs = new ArrayList<>(db.size());
                    for (int i = 0; i < db.size(); i++) {
                        QSequence s = db.sequences().get(rnd.nextInt(db.size()));
                        double[] q = new double[s.length()];
                        for (int p = 0; p < s.length(); p++) {
                            q[p] = s.quantityAt(p);
                        }
                        seqs.add(new QSequence(i, s.itemsView(), q));
                    }
                    Map<Integer, Double> external = new HashMap<>();
                    for (QSequence s : seqs) {
                        for (int p = 0; p < s.length(); p++) {
                            external.put(s.itemAt(p), db.externalUtility(s.itemAt(p)));
                        }
                    }
                    sample = new QDatabase(db.name(), seqs, external);
                }
                QDatabase flat = DatabaseLoader.withQuantitiesForcedToOne(sample);
                MinerConfig config = new MinerConfig();
                config.constraints = constraints;
                config.k = kMax;
                config.maxPatternLength = maxLength;
                MinerConfig flatConfig = config.copy();
                flatConfig.quantitiesForcedToOne = true;
                RankingComparison.Scored a = RankingComparison.mine(sample, config);
                RankingComparison.Scored f = RankingComparison.mine(flat, flatConfig);
                StringBuilder row = new StringBuilder(dataset).append(',').append(b);
                for (int k : ks) {
                    RankingComparison.Result r = RankingComparison.compare(prefix(a, k), prefix(f, k));
                    row.append(',').append(r.jaccard()).append(',').append(r.kendallTauB());
                }
                out.println(row);
                out.flush();
            }
        }
        System.out.println("run_dir=" + runDir);
    }

    /**
     * Per-position contributions to AU for the fixed patterns of the propagation grid (the
     * unperturbed top-auSet of the same mining). For each pattern and sequence, the occurrence set
     * the exact window program selects is rebuilt with reconstruction, and every position it uses
     * contributes w = q * external utility. A position is used at most once (one-off condition), so
     * AU * |P| = sum of w; the run refuses when that sum differs from the miner's own AU.
     *
     * <p>First-order prediction under independent multiplicative noise of standard deviation s on
     * every position, with the selected set unchanged: SD(AU'/AU) = s * sqrt(sum w^2) / sum w =
     * s / sqrt(n_eff), n_eff = (sum w)^2 / sum w^2. The columns give sum w, sum w^2, n_eff, the
     * largest share of one position, and whether some sequence admits a second optimal set (then
     * the contributions are those of the set the program returns, not unique).
     */
    static void contributions(QDatabase db, String dataset, Path outputDir, Constraints constraints,
                              int maxLength, int kMax, int auSet, String label, boolean fault,
                              boolean dumpPositions)
            throws Exception {
        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = kMax;
        config.maxPatternLength = maxLength;
        RankingComparison.Scored ref = RankingComparison.mine(db, config);
        List<Pattern> fixed = ref.ranking().subList(0, Math.min(auSet, ref.ranking().size()));

        RunMetadata metadata = RunMetadata.create("au-contributions", label);
        metadata.put("dataset", dataset);
        metadata.put("au_set", auSet);
        metadata.put("k", kMax);
        metadata.put("selector", "window-dp with reconstruction");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        iuauoosp.index.PositionDictionary dictionary = iuauoosp.index.PositionDictionary.build(db);
        iuauoosp.occurrence.OccurrenceEnumerator enumerator = new iuauoosp.occurrence.OccurrenceEnumerator(
                dictionary, constraints, true, new iuauoosp.instrument.Counters());
        iuauoosp.select.WmnosWindowDP selector =
                new iuauoosp.select.WmnosWindowDP(constraints).withReconstruction();
        int refused = 0;
        // With --dump-positions, every position of every selected occurrence is also written, so an
        // example pattern can be traced back to the source rows (sequence, position, quantity, w).
        PrintWriter positionsOut = dumpPositions
                ? new PrintWriter(Files.newBufferedWriter(runDir.resolve("positions.csv"))) : null;
        if (positionsOut != null) {
            positionsOut.println("rank,sequence_index,sequence_id,occurrence,position,item,quantity,w");
        }
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(runDir.resolve("contributions.csv")))) {
            out.println("dataset,rank,pattern,au,sum_w,sum_w2,positions_used,sequences_used,n_eff,"
                    + "largest_share,au_relative_mismatch");
            for (int r = 0; r < fixed.size(); r++) {
                Pattern pattern = fixed.get(r);
                double sumW = 0;
                double sumW2 = 0;
                double largest = 0;
                long used = 0;
                int sequencesUsed = 0;
                int sequenceIndex = -1;
                for (QSequence s : db.sequences()) {
                    sequenceIndex++;
                    List<iuauoosp.model.Occurrence> occurrences = enumerator.enumerate(pattern, s);
                    if (occurrences.isEmpty()) {
                        continue;
                    }
                    iuauoosp.select.SelectionResult result = selector.select(occurrences, false);
                    if (result.selectedCount() == 0) {
                        continue;
                    }
                    sequencesUsed++;
                    Set<Integer> seen = new java.util.HashSet<>();
                    for (int index : result.selectedIndices()) {
                        for (int p : occurrences.get(index).positions()) {
                            if (!seen.add(p)) {
                                throw new IllegalStateException("position " + p + " used twice in sequence "
                                        + s.sequenceId() + " for " + pattern);
                            }
                            double w = s.quantityAt(p) * db.externalUtility(s.itemAt(p));
                            if (positionsOut != null) {
                                positionsOut.printf("%d,%d,%s,%d,%d,%d,%s,%s%n", r + 1, sequenceIndex,
                                        s.sequenceId(), index, p, s.itemAt(p), s.quantityAt(p), w);
                            }
                            if (fault && r == 0 && used == 0) {
                                w *= 2; // fault injection: one contribution doubled
                            }
                            sumW += w;
                            sumW2 += w * w;
                            largest = Math.max(largest, w);
                            used++;
                        }
                    }
                }
                double au = ref.scoreOf(pattern);
                double mismatch = Math.abs(sumW / pattern.length() - au) / Math.max(Math.abs(au), 1e-300);
                if (mismatch > 1e-9) {
                    refused++;
                }
                out.printf("%s,%d,%s,%s,%s,%s,%d,%d,%s,%s,%s%n", dataset, r + 1,
                        pattern.toString().replace(",", ";").replace(" ", ""), au, sumW, sumW2, used,
                        sequencesUsed, sumW * sumW / sumW2, largest / sumW, mismatch);
            }
        } finally {
            if (positionsOut != null) {
                positionsOut.close();
            }
        }
        System.out.println("run_dir=" + runDir);
        if (refused > 0) {
            System.out.println("REFUSED: " + refused + " of " + fixed.size()
                    + " patterns have contributions that do not sum to the miner's AU");
            System.exit(1);
        }
        System.out.println(fixed.size() + " patterns, contributions sum to the miner's AU for all");
    }

    /** Position of a value in a list of doubles, compared exactly as parsed; -1 when absent. */
    static int indexOf(List<Double> values, double v) {
        for (int i = 0; i < values.size(); i++) {
            if (Double.compare(values.get(i), v) == 0) {
                return i;
            }
        }
        return -1;
    }

    /** The first k entries of a scored ranking, keeping its miner so other patterns can be scored. */
    static RankingComparison.Scored prefix(RankingComparison.Scored s, int k) {
        List<Pattern> head = new ArrayList<>(s.ranking().subList(0, Math.min(k, s.ranking().size())));
        Map<Pattern, Double> scores = new HashMap<>(s.scores());
        return new RankingComparison.Scored(s.miner(), head, scores, s.checksum(), s.timer());
    }

    /**
     * A copy of {@code db} with every quantity multiplied by 1+ε. {@code range} receives the
     * smallest and largest factor applied. With {@code fault}, one position is multiplied by a
     * factor outside the recorded range (property-test fault injection only).
     */
    static QDatabase perturb(QDatabase db, double u, String family, SplittableRandom rnd,
                             double[] range, boolean fault) {
        List<QSequence> out = new ArrayList<>(db.size());
        Set<Integer> items = new LinkedHashSet<>();
        boolean faultDone = false;
        for (QSequence s : db.sequences()) {
            double[] q = new double[s.length()];
            for (int i = 0; i < s.length(); i++) {
                double f = 1 + epsilon(u, family, rnd);
                range[0] = Math.min(range[0], f);
                range[1] = Math.max(range[1], f);
                q[i] = s.quantityAt(i) * f;
                items.add(s.itemAt(i));
            }
            if (fault && !faultDone && s.length() > 0) {
                q[0] = s.quantityAt(0) * 5.0; // not recorded in range
                faultDone = true;
            }
            out.add(new QSequence(s.sequenceId(), s.itemsView(), q));
        }
        Map<Integer, Double> external = new HashMap<>();
        for (int item : items) {
            external.put(item, db.externalUtility(item));
        }
        return new QDatabase(db.name(), out, external);
    }

    static double epsilon(double u, String family, SplittableRandom rnd) {
        if (u == 0) {
            return 0;
        }
        switch (family) {
            case "normal": {
                while (true) {
                    // Box-Muller from the splittable stream, truncated at three standard deviations.
                    double z = Math.sqrt(-2 * Math.log(1 - rnd.nextDouble())) * Math.cos(2 * Math.PI * rnd.nextDouble());
                    if (Math.abs(z) <= 3) {
                        return u * z;
                    }
                }
            }
            case "uniform":
                return u * Math.sqrt(3) * (2 * rnd.nextDouble() - 1);
            default:
                throw new IllegalArgumentException("unknown family: " + family);
        }
    }

    /**
     * Scaling property on random small databases: for every pattern in the union of the
     * unperturbed and perturbed top-k, AU'(P)/AU(P) lies in the realised factor range.
     * Factors are drawn uniformly in [1-δ, 1+δ] with δ itself random in (0, 0.5].
     * Returns the exit status: 0 when the property holds (or, with the fault, when it is caught).
     */
    static int propertyTest(int databases, long seed, boolean injectFault) {
        Random random = new Random(seed);
        SplittableRandom rnd = new SplittableRandom(seed);
        long patternsChecked = 0;
        long violations = 0;
        long databasesWithViolation = 0;
        long certifiedPairs = 0;
        long certifiedFlips = 0;
        RunMinerVersusExhaustive.Setting[] settings = {
            new RunMinerVersusExhaustive.Setting("g0-2_s2-8_L3_a3_k10", new Constraints(0, 2, 2, 8), 3, 3, 10, 12),
            new RunMinerVersusExhaustive.Setting("g0-1_s2-6_L4_a2_k8", new Constraints(0, 1, 2, 6), 2, 4, 8, 12),
            new RunMinerVersusExhaustive.Setting("g0-3_s2-10_L3_a4_k6", new Constraints(0, 3, 2, 10), 4, 3, 6, 12),
        };
        for (int n = 0; n < databases; n++) {
            RunMinerVersusExhaustive.Setting s = settings[n % settings.length];
            QDatabase db = RunMinerVersusExhaustive.randomDatabase(random, s, "r" + n);
            MinerConfig config = new MinerConfig();
            config.constraints = s.c();
            config.k = s.k();
            config.maxPatternLength = s.maxLength();
            double delta = 0.5 * (1 - rnd.nextDouble()); // in (0, 0.5]
            double[] range = new double[] {Double.POSITIVE_INFINITY, 0};
            QDatabase p = perturb(db, delta / Math.sqrt(3), "uniform", rnd, range, injectFault);
            RankingComparison.Scored a = RankingComparison.mine(db, config);
            RankingComparison.Scored b = RankingComparison.mine(p, config);
            Set<Pattern> union = new LinkedHashSet<>(a.ranking());
            union.addAll(b.ranking());
            boolean bad = false;
            List<Pattern> list = new ArrayList<>(union);
            double[] x = new double[list.size()];
            double[] y = new double[list.size()];
            for (int i = 0; i < list.size(); i++) {
                x[i] = a.scoreOf(list.get(i));
                y[i] = b.scoreOf(list.get(i));
                patternsChecked++;
                if (x[i] <= 0) {
                    continue;
                }
                double ratio = y[i] / x[i];
                if (ratio < range[0] * (1 - 1e-12) || ratio > range[1] * (1 + 1e-12)) {
                    violations++;
                    bad = true;
                }
            }
            double cut = range[1] / range[0];
            for (int i = 0; i < list.size(); i++) {
                for (int j = 0; j < list.size(); j++) {
                    if (x[i] > cut * x[j]) {
                        certifiedPairs++;
                        if (!(y[i] > y[j])) {
                            certifiedFlips++;
                            bad = true;
                        }
                    }
                }
            }
            databasesWithViolation += bad ? 1 : 0;
        }
        System.out.printf("property test%s: %d databases, %d patterns checked, %d AU ratios outside the "
                        + "factor range (%d databases), %d certified pairs, %d flipped%n",
                injectFault ? " (fault injected)" : "", databases, patternsChecked, violations,
                databasesWithViolation, certifiedPairs, certifiedFlips);
        if (injectFault) {
            return violations > 0 ? 0 : 1;
        }
        return violations == 0 && certifiedFlips == 0 && patternsChecked > 0 ? 0 : 1;
    }

    private static List<Integer> ints(String csv) {
        List<Integer> out = new ArrayList<>();
        for (String t : csv.split(",")) {
            out.add(Integer.parseInt(t.trim()));
        }
        return out;
    }

    private static List<Double> doubles(String csv) {
        List<Double> out = new ArrayList<>();
        for (String t : csv.split(",")) {
            out.add(Double.parseDouble(t.trim()));
        }
        return out;
    }

    private RunQuantityUncertainty() {
    }
}
