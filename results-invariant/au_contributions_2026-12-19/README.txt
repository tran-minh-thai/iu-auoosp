Per-position contributions to AU of the fixed patterns of the propagation grid, and the test of
the first-order prediction SD(AU'/AU) = s / sqrt(n_eff) against the Monte Carlo spread.
Counts only, no time columns; development machine, commit 8683ceb.

Statement tested. With independent multiplicative noise of SD s on every position and the
selected one-off occurrence set unchanged, AU' / AU = 1 + sum_i w_i e_i / sum_i w_i, where w_i is
the utility of position i in the set the exact program selects; hence
SD(AU'/AU) = s * sqrt(sum w_i^2) / sum w_i = s / sqrt(n_eff), n_eff = (sum w)^2 / sum w^2.

Contributions (one run per database):
  java -Xmx8g -cp core/target/classes iuauoosp.cli.RunQuantityUncertainty --sequences <seq> \
      --utilities <util> --dataset <name> --out results-invariant/au_contributions_2026-12-19 \
      --contributions --label <name>
  Every run refuses unless the contributions sum to the miner's own AU (|P| * AU); the largest
  relative difference over 550 patterns is 4.6e-15. Fault injection (one contribution doubled)
  is refused, 1 of 50 patterns. The log of ONLINE_RETAIL_II_ALL is empty (0 bytes after the run);
  its contributions.csv has 50 rows and its au_relative_mismatch column is 0 for all of them.

Comparison:
  python3 tools/check_neff_prediction.py --contributions results-invariant/au_contributions_2026-12-19 \
      --grid results-invariant/uncertainty_2026-12-15 iuno-results/20261216-084049-1c98f29 \
      iuno-results/20261217-091138-48f6e81 iuno-results/20261218-232731-36c1a49 \
      --out results-invariant/au_contributions_2026-12-19/neff_vs_monte_carlo.csv
  python3 tools/check_neff_prediction.py --self-test   (6 cases)
  Pre-registered criterion (in the tool, written before the first comparison): the prediction
  holds when at least 95% of the (cell, pattern) ratios observed / predicted lie in [0.85, 1.15].
  Result: 4370 of 4400 (0.9932); 88 cells, 11 databases.
