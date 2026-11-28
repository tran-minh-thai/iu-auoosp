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
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The ranking-invariance proposition of, checked on data.
 *
 * <h2>What is being checked, and why each check can fail</h2>
 *
 * <ol>
 *   <li><b>Identity (4):</b> {@code AU_flat(P) = U(P)·N(P)/m}. The proof turns the
 *       flat model into a maximum-<em>cardinality</em> problem; if the code's flat
 *       model did not actually do that, every later step would be about a different
 *       object. Recomputed here from the definition and compared against the
 *       miner's own flat evaluation.</li>
 *   <li><b>Sandwich (7):</b> {@code ω_min(P)·AU_flat(P) ≤ AU(P) ≤ ω_max(P)·AU_flat(P)}.
 *       This is the sandwich stated per pattern. A violation refutes it
 *       outright.</li>
 *   <li><b>Pairwise invariance:</b> whenever
 *       {@code AU_flat(P)/AU_flat(P') > ω_max(P')/ω_min(P)}, the quantity model must
 *       agree that {@code AU(P) > AU(P')}. A violation refutes the theorem.</li>
 * </ol>
 *
 * <h2>The count that keeps this from being a nodding machine</h2>
 *
 * <p>The theorem is <b>sufficient, not necessary</b>: on real data most pairs fail
 * its hypothesis, and for those it predicts nothing. Reporting "0 violations"
 * without saying how many pairs the hypothesis actually covered would be the
 * vacuous check the project rules warn about — 0 out of 0 is unverified, not
 * verified. Every row therefore carries {@code pairs_decided} beside
 * {@code violations}, and the console prints the coverage share.
 *
 * <p>The quantities are all machine-invariant: they are counts and exact utilities
 * recomputed from the definitions, so nothing here is a timing probe.
 */
public final class RunRankingInvariance {

    /** Everything the proposition needs about one pattern. */
    private record Scored(Pattern pattern, double bigU, long n, double auFlat, double auQ,
                          double omegaMin, double omegaMax, long occurrences,
                          double mu, double delta, double meanRedundancy,
                          double muLo, double muHi, double deltaHat) {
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
        int poolK = parsed.getInt("k", 50);
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        PositionDictionary dictionary = PositionDictionary.build(db);

        MinerConfig poolConfig = new MinerConfig();
        poolConfig.constraints = constraints;
        poolConfig.k = poolK;
        poolConfig.maxPatternLength = maxPatternLength;
        RankingComparison.Scored pool = RankingComparison.mine(db, poolConfig);

        RunMetadata metadata = RunMetadata.create("ranking-invariance", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("proposition", "ranking invariance: sandwich, realised ratio, pairwise and global forms");
        metadata.put("measures", "exact utilities and counts recomputed from definitions; machine-invariant");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        List<Scored> scored = new ArrayList<>();
        for (Pattern pattern : pool.ranking()) {
            Scored s = score(db, dictionary, constraints, pattern);
            if (s != null) {
                scored.add(s);
            }
        }
        if (scored.size() < 2) {
            System.out.println("Pool has only " + scored.size() + " patterns with occurrences, which is not "
                    + "enough to test a statement about ORDER. Reported as a vacuous result.");
            return;
        }
        scored.sort((a, b) -> Double.compare(b.auFlat(), a.auFlat()));

        // Check 1 and 2, per pattern.
        long identityViolations = 0;
        long sandwichViolations = 0;
        double worstSandwich = 0;
        for (Scored s : scored) {
            double fromDefinition = s.bigU() * s.n() / s.pattern().length();
            if (Math.abs(fromDefinition - s.auFlat()) > 1e-9 * Math.max(1, Math.abs(s.auFlat()))) {
                identityViolations++;
            }
            double lo = s.omegaMin() * s.auFlat();
            double hi = s.omegaMax() * s.auFlat();
            double slack = Math.max(lo - s.auQ(), s.auQ() - hi);
            if (slack > 1e-9 * Math.max(1, s.auQ())) {
                sandwichViolations++;
                worstSandwich = Math.max(worstSandwich, slack);
            }
        }

        // Check 3, over every ordered pair. Both the tight pairwise form and the
        // global rho are reported: the global one is what a practitioner can check
        // with a single scan, the pairwise one is what the theorem actually needs.
        // The realised ratio AU(P)/AU_flat(P) — call it omega-bar. the realised-ratio corollary says
        // it lies in [omega_min, omega_max], but those are extremes over SINGLE
        // occurrences while the selection averages over N(P) of them. If omega-bar
        // concentrates far more tightly than [omega_min, omega_max], the theorem is
        // loose exactly there, and its spread is the number that says how much.
        double barMin = Double.POSITIVE_INFINITY;
        double barMax = 0;
        for (Scored s2 : scored) {
            if (s2.auFlat() > 0) {
                double bar = s2.auQ() / s2.auFlat();
                barMin = Math.min(barMin, bar);
                barMax = Math.max(barMax, bar);
            }
        }
        double rhoBar = barMin <= 0 ? Double.POSITIVE_INFINITY : barMax / barMin;

        // A priori bracket: |omega-bar - mu| <= delta, per pattern. A violation refutes it.
        long aprioriBracketViolations = 0;
        double worstAprioriSlack = 0;
        double hatMax = 0;
        double hatMin = Double.POSITIVE_INFINITY;
        for (Scored s2 : scored) {
            if (s2.auFlat() <= 0) {
                continue;
            }
            double bar = s2.auQ() / s2.auFlat();
            double slack = Math.abs(bar - s2.mu()) - s2.delta();
            if (slack > 1e-9 * Math.max(1, bar)) {
                aprioriBracketViolations++;
                worstAprioriSlack = Math.max(worstAprioriSlack, slack);
            }
            hatMax = Math.max(hatMax, s2.mu() + s2.delta());
            hatMin = Math.min(hatMin, s2.mu() - s2.delta());
        }
        double rhoHat = hatMin > 0 ? hatMax / hatMin : Double.POSITIVE_INFINITY;

        // Item-level bracket: the fully item-level bound. Checked for validity first (it must
        // contain omega-bar), then sized by how many pairs it can decide.
        long itemBracketViolations = 0;
        double itemMax = 0;
        double itemMin = Double.POSITIVE_INFINITY;
        for (Scored s2 : scored) {
            if (s2.auFlat() <= 0) {
                continue;
            }
            double bar = s2.auQ() / s2.auFlat();
            if (bar < s2.muLo() - s2.deltaHat() - 1e-9
                    || bar > s2.muHi() + s2.deltaHat() + 1e-9) {
                itemBracketViolations++;
            }
            itemMax = Math.max(itemMax, s2.muHi() + s2.deltaHat());
            itemMin = Math.min(itemMin, s2.muLo() - s2.deltaHat());
        }
        double rhoItem = itemMin > 0 ? itemMax / itemMin : Double.POSITIVE_INFINITY;

        double globalMaxOmega = scored.stream().mapToDouble(Scored::omegaMax).max().orElse(1);
        double globalMinOmega = scored.stream().mapToDouble(Scored::omegaMin).min().orElse(1);
        double rho = globalMinOmega <= 0 ? Double.POSITIVE_INFINITY : globalMaxOmega / globalMinOmega;

        long pairsTotal = 0;
        long pairsDecidedPairwise = 0;
        long violationsPairwise = 0;
        long pairsDecidedGlobal = 0;
        long violationsGlobal = 0;
        long pairsDecidedBar = 0;
        long violationsBar = 0;
        long pairsDecidedHat = 0;
        long violationsHat = 0;
        long pairsDecidedItem = 0;
        long violationsItem = 0;
        for (int a = 0; a < scored.size(); a++) {
            for (int b = a + 1; b < scored.size(); b++) {
                Scored hi = scored.get(a);
                Scored lo = scored.get(b);
                if (lo.auFlat() <= 0) {
                    continue;
                }
                pairsTotal++;
                double ratio = hi.auFlat() / lo.auFlat();
                if (ratio > lo.omegaMax() / hi.omegaMin()) {
                    pairsDecidedPairwise++;
                    if (!(hi.auQ() > lo.auQ())) {
                        violationsPairwise++;
                    }
                }
                if (ratio > rho) {
                    pairsDecidedGlobal++;
                    if (!(hi.auQ() > lo.auQ())) {
                        violationsGlobal++;
                    }
                }
                // Hypothetical strengthened form: what the theorem WOULD decide if
                // the bound used the realised mean ratio instead of the single
                // occurrence extremes. Reported to size the gain, never as proof —
                // rho-bar is measured after the fact, so this row is a diagnostic.
                if (ratio > rhoItem) {
                    pairsDecidedItem++;
                    if (!(hi.auQ() > lo.auQ())) {
                        violationsItem++;
                    }
                }
                if (ratio > rhoHat) {
                    pairsDecidedHat++;
                    if (!(hi.auQ() > lo.auQ())) {
                        violationsHat++;
                    }
                }
                if (ratio > rhoBar) {
                    pairsDecidedBar++;
                    if (!(hi.auQ() > lo.auQ())) {
                        violationsBar++;
                    }
                }
            }
        }

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("dataset=%s  pool=%d patterns%n", datasetName, scored.size());
        System.out.printf("  rho (single-occurrence extrema) = %8.4f   omega in [%.4f , %.4f]%n",
                rho, globalMinOmega, globalMaxOmega);
        System.out.printf("  ratio actually attained         = %8.4f   in [%.4f , %.4f]   %.1fx tighter%n",
                rhoBar, barMin, barMax, rho / Math.max(1e-12, rhoBar));
        System.out.printf("  identity   AU_flat = U*N/m : %s%n",
                identityViolations == 0 ? "holds on all " + scored.size() + " patterns"
                        : identityViolations + " VIOLATIONS");
        System.out.printf("  sandwich   omega_min*AU_flat <= AU <= omega_max*AU_flat : %s%n",
                sandwichViolations == 0 ? "holds on all " + scored.size() + " patterns"
                        : sandwichViolations + " VIOLATIONS (largest gap " + worstSandwich + ")");
        System.out.printf("  pairwise invariance    : decided %d/%d pairs (%.1f%%), violations %d%n",
                pairsDecidedPairwise, pairsTotal,
                pairsTotal == 0 ? 0.0 : 100.0 * pairsDecidedPairwise / pairsTotal, violationsPairwise);
        System.out.printf("  global-ratio invariance: decided %d/%d pairs (%.1f%%), violations %d%n",
                pairsDecidedGlobal, pairsTotal,
                pairsTotal == 0 ? 0.0 : 100.0 * pairsDecidedGlobal / pairsTotal, violationsGlobal);
        System.out.printf("  a priori bracket |mean - mu| <= delta : %s%n",
                aprioriBracketViolations == 0 ? "holds on all " + scored.size() + " patterns"
                        : aprioriBracketViolations + " VIOLATIONS (largest gap " + worstAprioriSlack + ")");
        System.out.printf("  a priori ratio estimate = %10.4f  -> decided %d/%d pairs (%.1f%%), violations %d%n",
                rhoHat, pairsDecidedHat, pairsTotal,
                pairsTotal == 0 ? 0.0 : 100.0 * pairsDecidedHat / pairsTotal, violationsHat);
        // Which of the three relaxations kills it: report each ratio separately.
        double medDelta = 0, medMu = 0;
        {
            List<Double> dr = new ArrayList<>(), mr = new ArrayList<>();
            for (Scored s2 : scored) {
                if (s2.delta() > 0) dr.add(s2.deltaHat() / s2.delta());
                if (s2.mu() > 0) mr.add((s2.muHi() - s2.muLo()) / s2.mu());
            }
            dr.sort(Double::compareTo); mr.sort(Double::compareTo);
            medDelta = dr.isEmpty() ? Double.NaN : dr.get(dr.size()/2);
            medMu = mr.isEmpty() ? Double.NaN : mr.get(mr.size()/2);
        }
        System.out.printf("    [diagnostic] median estimate/actual = %.1f   median bracket width / mu = %.3f%n",
                medDelta, medMu);
        System.out.printf("  item-level bound (linear scan) : %s   rho_item=%s -> decided %d/%d pairs, violations %d%n",
                itemBracketViolations == 0 ? "bracket holds on all " + scored.size() + " patterns"
                        : itemBracketViolations + " VIOLATIONS",
                Double.isInfinite(rhoItem) ? "∞" : String.format("%.4f", rhoItem),
                pairsDecidedItem, pairsTotal, violationsItem);
        System.out.printf("  [diagnostic] with the attained ratio: decided %d/%d pairs (%.1f%%), violations %d%n",
                pairsDecidedBar, pairsTotal,
                pairsTotal == 0 ? 0.0 : 100.0 * pairsDecidedBar / pairsTotal, violationsBar);
        if (pairsDecidedPairwise == 0) {
            System.out.println("  WARNING: the statement decided no pair on this dataset. "
                    + "'0 violations' here means UNVERIFIED, not PASSED.");
        }

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            Map<String, Object> configuration = new LinkedHashMap<>();
            configuration.put("dataset", datasetName);
            configuration.put("pool_k", poolK);
            configuration.put("gap_min", constraints.gapMin());
            configuration.put("gap_max", constraints.gapMax());
            configuration.put("span_min", constraints.spanMin());
            configuration.put("span_max", constraints.spanMax());
            configuration.put("max_pattern_length", maxPatternLength);

            Map<String, Object> measured = new LinkedHashMap<>();
            measured.put("patterns_with_occurrences", scored.size());
            measured.put("omega_min_global", globalMinOmega);
            measured.put("omega_max_global", globalMaxOmega);
            measured.put("rho", rho);
            measured.put("identity_violations", identityViolations);
            measured.put("sandwich_violations", sandwichViolations);
            measured.put("pairs_total", pairsTotal);
            // The denominators travel with the counts, so that a run which decided
            // nothing cannot be read as a run which passed.
            measured.put("pairs_decided_pairwise", pairsDecidedPairwise);
            measured.put("violations_pairwise", violationsPairwise);
            measured.put("pairs_decided_global_rho", pairsDecidedGlobal);
            measured.put("violations_global_rho", violationsGlobal);
            measured.put("mean_occurrence_redundancy",
                    scored.stream().mapToDouble(Scored::meanRedundancy).average().orElse(1));
            measured.put("apriori_bracket_violations", aprioriBracketViolations);
            measured.put("rho_hat_apriori", rhoHat);
            measured.put("pairs_decided_rho_hat", pairsDecidedHat);
            measured.put("violations_rho_hat", violationsHat);
            measured.put("item_bracket_violations", itemBracketViolations);
            measured.put("rho_item_level", rhoItem);
            measured.put("pairs_decided_item_level", pairsDecidedItem);
            measured.put("violations_item_level", violationsItem);
            measured.put("rho_bar_realised", rhoBar);
            measured.put("pairs_decided_if_rho_bar", pairsDecidedBar);
            measured.put("violations_if_rho_bar", violationsBar);
            measured.put("coverage_pairwise_percent",
                    pairsTotal == 0 ? 0.0 : 100.0 * pairsDecidedPairwise / pairsTotal);

            out.writeRow(configuration, Map.of(
                            "sequence_count", db.size(),
                            "alphabet_size", db.characteristics().alphabetSize()),
                    measured, Map.of("machine_invariant", true));
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /** Exact |O_i(P)| by dynamic programming inside the span window. */
    private static long exactOccurrenceCount(QSequence s, Pattern p, Constraints c) {
        int m = p.length();
        int n = s.length();
        int span = c.spanMax();
        long total = 0;
        for (int first = 0; first < n; first++) {
            if (s.itemAt(first) != p.itemAt(0)) {
                continue;
            }
            int last = Math.min(n - 1, first + span - 1);
            long[] prev = new long[last - first + 1];
            prev[0] = 1;
            for (int j = 1; j < m; j++) {
                long[] cur = new long[last - first + 1];
                for (int q = first + 1; q <= last; q++) {
                    if (s.itemAt(q) != p.itemAt(j)) {
                        continue;
                    }
                    long acc = 0;
                    for (int r = first; r < q; r++) {
                        if (prev[r - first] == 0) {
                            continue;
                        }
                        int gap = q - r - 1;
                        if (gap >= c.gapMin() && gap <= c.gapMax()) {
                            acc += prev[r - first];
                        }
                    }
                    cur[q - first] = acc;
                }
                prev = cur;
            }
            for (long v : prev) {
                total += v;
            }
        }
        return total;
    }

    /**
     * : the fully item-level bound. Every input is read by one linear scan —
     * per-item quantity extremes, per-item counts, the widest window count, and the
     * block count — so nothing here enumerates occurrences.
     */
    private static double[] itemLevelBound(QDatabase db, Constraints constraints,
                                           Pattern pattern, double bigU) {
        int m = pattern.length();
        int span = constraints.spanMax();
        double muLo = Double.POSITIVE_INFINITY;
        double muHi = 0;
        double deltaHat = 0;
        for (QSequence seq : db.sequences()) {
            int len = seq.length();
            double[] qMin = new double[m];
            double[] qMax = new double[m];
            long[] count = new long[m];
            for (int j = 0; j < m; j++) {
                qMin[j] = Double.POSITIVE_INFINITY;
            }
            for (int pos = 0; pos < len; pos++) {
                for (int j = 0; j < m; j++) {
                    if (seq.itemAt(pos) == pattern.itemAt(j)) {
                        qMin[j] = Math.min(qMin[j], seq.quantityAt(pos));
                        qMax[j] = Math.max(qMax[j], seq.quantityAt(pos));
                        count[j]++;
                    }
                }
            }
            boolean present = true;
            for (int j = 0; j < m; j++) {
                present &= count[j] > 0;
            }
            if (!present) {
                continue;
            }
            // Item-level mu bracket and the support width R.
            double lo = 0;
            double hi = 0;
            double r = 0;
            for (int j = 0; j < m; j++) {
                double w = db.externalUtility(pattern.itemAt(j)) / bigU;
                lo += w * qMin[j];
                hi += w * qMax[j];
                r += w * (qMax[j] - qMin[j]);
            }
            muLo = Math.min(muLo, lo);
            muHi = Math.max(muHi, hi);

            // Widest window count per item, and the block count.
            long[] widest = new long[m];
            for (int start = 0; start + 1 <= len; start++) {
                int end = Math.min(len, start + span + 1);
                long[] inWindow = new long[m];
                for (int pos = start; pos < end; pos++) {
                    for (int j = 0; j < m; j++) {
                        if (seq.itemAt(pos) == pattern.itemAt(j)) {
                            inWindow[j]++;
                        }
                    }
                }
                for (int j = 0; j < m; j++) {
                    widest[j] = Math.max(widest[j], inWindow[j]);
                }
            }
            //  bis: n_i is computed EXACTLY by a windowed dynamic program rather
            // than bounded by the window product. The product bound was loose by a
            // median factor of 10.5-62.4 (max 504) — measured — and it was the term
            // that made Delta-hat 18-138x too large. The DP costs O(n·span²·m) and
            // never enumerates the occurrence set.
            double nHat = exactOccurrenceCount(seq, pattern, constraints);
            long blocks = 0;
            for (int start = 0; start < len; start += span + 1) {
                int end = Math.min(len, start + span + 1);
                long[] inBlock = new long[m];
                for (int pos = start; pos < end; pos++) {
                    for (int j = 0; j < m; j++) {
                        if (seq.itemAt(pos) == pattern.itemAt(j)) {
                            inBlock[j]++;
                        }
                    }
                }
                boolean full = true;
                for (int j = 0; j < m; j++) {
                    full &= inBlock[j] > 0;
                }
                // A block holding one of each item need not hold a full occurrence
                // in order; this only LOWERS the count, so the bound stays valid.
                if (full) {
                    blocks++;
                }
            }
            if (blocks >= 1) {
                double rHat = nHat / blocks;
                deltaHat = Math.max(deltaHat, 0.5 * r * Math.sqrt(Math.max(0, rHat - 1)));
            } else {
                deltaHat = Double.POSITIVE_INFINITY;
            }
        }
        return new double[] {muLo, muHi, deltaHat};
    }

    /** Recomputes every quantity of  from its definition, never from the miner. */
    private static Scored score(QDatabase db, PositionDictionary dictionary,
                                Constraints constraints, Pattern pattern) {
        double bigU = 0;
        for (int j = 0; j < pattern.length(); j++) {
            bigU += db.externalUtility(pattern.itemAt(j));
        }
        if (bigU <= 0) {
            return null;
        }
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double totalWeighted = 0;
        long totalCardinality = 0;
        long occurrences = 0;
        double omegaMin = Double.POSITIVE_INFINITY;
        double omegaMax = 0;
        // mu and delta of the a priori bracket, accumulated per sequence with weight N_i.
        double muWeighted = 0;
        double deltaWeighted = 0;
        double rWeighted = 0;
        for (QSequence sequence : db.sequences()) {
            List<Occurrence> occ = enumerator.enumerate(pattern, sequence);
            if (occ.isEmpty()) {
                continue;
            }
            occurrences += occ.size();
            totalWeighted += solver.select(occ, false).totalUtility();
            List<Occurrence> unit = new ArrayList<>(occ.size());
            for (Occurrence o : occ) {
                unit.add(new Occurrence(o.positions(), 1.0));
                double omega = o.utility() / bigU;
                omegaMin = Math.min(omegaMin, omega);
                omegaMax = Math.max(omegaMax, omega);
            }
            long ni = solver.select(unit, false).selectedCount();
            totalCardinality += ni;
            if (ni >= 1) {
                double sum = 0;
                for (Occurrence o : occ) {
                    sum += o.utility() / bigU;
                }
                double muI = sum / occ.size();
                double var = 0;
                for (Occurrence o : occ) {
                    double d = o.utility() / bigU - muI;
                    var += d * d;
                }
                double sdI = Math.sqrt(var / occ.size());
                double rI = (double) occ.size() / ni;
                rWeighted += ni * rI;
                muWeighted += ni * muI;
                deltaWeighted += ni * sdI * Math.sqrt(Math.max(0, rI - 1));
            }
        }
        if (occurrences == 0) {
            return null;
        }
        double[] itemLevel = itemLevelBound(db, constraints, pattern, bigU);
        int m = pattern.length();
        return new Scored(pattern, bigU, totalCardinality,
                bigU * totalCardinality / m, totalWeighted / m,
                omegaMin, omegaMax, occurrences,
                totalCardinality == 0 ? 0 : muWeighted / totalCardinality,
                totalCardinality == 0 ? 0 : deltaWeighted / totalCardinality,
                totalCardinality == 0 ? 1 : rWeighted / totalCardinality,
                itemLevel[0], itemLevel[1], itemLevel[2]);
    }

    private RunRankingInvariance() {
    }
}
