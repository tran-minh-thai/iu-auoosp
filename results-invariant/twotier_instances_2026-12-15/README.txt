Per-instance export of the greedy-versus-exact selection probe for the four databases whose
earlier runs (mined_k50_twotier_2026-08-28) did not keep instances, and 95% intervals for the
table's three columns on all nine databases with at least one instance.
Counts only (no time or memory columns); any machine gives the same values.

Runs (development machine, commit 06a22e2 plus the uncommitted tools of this change):
  java -Xmx8g -cp core/target/classes iuauoosp.cli.RunProbes --sequences <seq> --utilities <util> \
      --dataset <name> --out results-invariant/twotier_instances_2026-12-15 \
      --pattern-source mined --k 50 --export-instances true
  for baby, ONLINE_RETAIL_II_ALL, ONLINE_RETAIL_II_QTY, FIFA. Each run's pooled row equals the row of
  mined_k50_twotier_2026-08-28 for the same database in the six columns the table reads
  (instances, undercount rate, loss median, loss p90, exact and greedy cardinality totals): 4/4.
  BMS1 and SIGN have no instance with two or more occurrences, so no rate is defined for them.
  The five biological databases use twotier_instances_2026-12-08.

Intervals:
  python3 tools/bootstrap_twotier.py results-invariant/twotier_instances_2026-12-15/bootstrap_intervals.csv \
      results-invariant/twotier_instances_2026-12-15/*/instances.csv \
      results-invariant/twotier_instances_2026-12-08/*/instances.csv
  Percentile bootstrap, 1000 resamples, seed 20261215. Unit: the sequence (cluster bootstrap); the
  biological databases are single sequences, so their instances (one per pattern) are resampled.
  The tool refuses when its point estimates differ from the run's own pooled row.
  Where no instance is undercounted the bootstrap interval is [0, 0]; the column
  undercount_rate_cp_upper then gives the exact one-sided 97.5% bound 1 - 0.025^(1/n).
  python3 tools/bootstrap_twotier.py --self-test   (8 cases, including a column swap)
