Ranking-invariance criterion on all eleven databases (counts only; machine-invariant).

Command, run once per database from the repository root (classes built from commit dbc98e0):
  java -Xmx8g -cp core/target/classes iuauoosp.cli.RunRankingInvariance \
       --sequences <dir>/<name>.seq --utilities <dir>/<name>.util --dataset <name> \
       --out results-invariant/ranking_invariance_2026-12-19 --label <name>
with <dir> = datasets for BMS1, SIGN, FIFA, ONLINE_RETAIL_II_ALL, ONLINE_RETAIL_II_QTY and datasets/nettree for
the rest; defaults k 50, gap [0, 2], span [2, 8], maximum pattern length 4. <name>.log holds each run's output.

Earlier run: iuno-results/20260818-130456/ranking-invariance_* covered eight databases (code commit c141ecd,
d5745cb after the history rewrite). Matched by dataset, all 33 columns the two runs share (36 minus run_id
and two renamed columns: theorem17_violations is now apriori_bracket_violations, theorem23_violations is now
item_bracket_violations; both are 0 in both runs) compare equal on those eight, so the earlier numbers stand. New here: COV_rna07w (COV-7h),
COV_rna24w (COV-24h), RPL7A_geuv.

Result for the three new databases: rho_hat (a priori) is infinite, because some position has quantity 0 in
the depth track, so no pair is decided a priori; with the realised ratio, 187, 161 and 50 of the 1,225 pairs
are decided. Every violation column is 0 on all eleven databases.

git_tree in run_meta.json reads MODIFIED with one path: this output directory itself, written during the run.
