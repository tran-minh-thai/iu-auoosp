// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exports the ranking comparison of the internal-utility gate with its definition
 * spelled out: the same two mined rankings (quantities kept versus quantities
 * forced to one), compared through {@link RankingComparison#compare}, plus
 * the tie counts behind tau-b and a rank-based tau-b over the top-k lists in
 * which a pattern missing from a list takes the shared rank k+1.
 *
 * <p>The score-based columns are the quantities the gate already reports and must
 * reproduce its stored rows; the rank-based columns are an independent variant.
 */
public final class RunRankingExport {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));
        List<Integer> ks = new ArrayList<>();
        for (String t : parsed.get("k-values", "10,20,50,100").split(",")) {
            ks.add(Integer.parseInt(t.trim()));
        }
        QDatabase withQ = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        QDatabase flat = DatabaseLoader.withQuantitiesForcedToOne(withQ);

        RunMetadata metadata = RunMetadata.create("ranking-export", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.getFileName().toString());
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata);
             PrintWriter detail = new PrintWriter(Files.newBufferedWriter(runDir.resolve("universe.csv")))) {
            detail.println("k,pattern,rank_with_quantities,rank_quantities_one,score_with_quantities,score_quantities_one");
            for (int k : ks) {
                MinerConfig config = new MinerConfig();
                config.constraints = constraints;
                config.k = k;
                config.maxPatternLength = parsed.getInt("max-pattern-length", 4);
                MinerConfig flatConfig = config.copy();
                flatConfig.quantitiesForcedToOne = true;
                RankingComparison.Scored a = RankingComparison.mine(withQ, config);
                RankingComparison.Scored b = RankingComparison.mine(flat, flatConfig);
                RankingComparison.Result r = RankingComparison.compare(a, b);

                // Rank-based variant: position in each list, missing = k + 1 (shared).
                int n = r.union().size();
                double[] ra = new double[n];
                double[] rb = new double[n];
                for (int i = 0; i < n; i++) {
                    Pattern p = r.union().get(i);
                    int ia = a.ranking().indexOf(p);
                    int ib = b.ranking().indexOf(p);
                    ra[i] = ia < 0 ? a.ranking().size() + 1 : ia + 1;
                    rb[i] = ib < 0 ? b.ranking().size() + 1 : ib + 1;
                    detail.println(String.join(",", String.valueOf(k),
                            p.toString().replace(",", ";").replace(" ", ""),
                            ia < 0 ? "" : String.valueOf(ia + 1), ib < 0 ? "" : String.valueOf(ib + 1),
                            String.valueOf(r.referenceScores()[i]), String.valueOf(r.armScores()[i])));
                }
                // Ranks run opposite to scores, so negate one side to keep the sign convention.
                double[] na = new double[n];
                double[] nb = new double[n];
                for (int i = 0; i < n; i++) { na[i] = -ra[i]; nb[i] = -rb[i]; }
                long[] sc = RankingComparison.pairCounts(r.referenceScores(), r.armScores());
                long[] rc = RankingComparison.pairCounts(na, nb);

                Map<String, Object> cfg = new LinkedHashMap<>();
                cfg.put("dataset", datasetName);
                cfg.put("k", k);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("jaccard_topk", r.jaccard());
                m.put("intersection_size", r.intersectionSize());
                m.put("union_size", r.unionSize());
                m.put("kendall_tau_b_score_over_union", r.kendallTauB());
                m.put("score_pairs_concordant", sc[0]);
                m.put("score_pairs_discordant", sc[1]);
                m.put("score_pairs_tied_both", sc[2]);
                m.put("score_pairs_tied_with_quantities_only", sc[3]);
                m.put("score_pairs_tied_quantities_one_only", sc[4]);
                m.put("kendall_tau_b_rank_missing_shared", RankingComparison.kendallTauB(na, nb));
                m.put("rank_pairs_tied_both", rc[2]);
                m.put("rank_pairs_tied_with_quantities_only", rc[3]);
                m.put("rank_pairs_tied_quantities_one_only", rc[4]);
                out.writeRow(cfg, Map.of("sequence_count", withQ.size()), m, Map.of("machine_invariant", true));
                System.out.printf("%s k=%d jaccard=%.4f tau_score=%.4f tau_rank=%.4f union=%d%n",
                        datasetName, k, r.jaccard(), r.kendallTauB(),
                        RankingComparison.kendallTauB(na, nb), n);
            }
        }
        System.out.println("run_dir=" + runDir);
    }

    private RunRankingExport() {
    }
}
