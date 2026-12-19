Summary of the quantity-uncertainty propagation on all eleven databases. Counts and rank
statistics only, no time columns.

Inputs:
  results-invariant/uncertainty_2026-12-15            eight databases, development machine, commit 41c8e6c
  iuno-results/20261216-084049-1c98f29                ONLINE_RETAIL_II_ALL, measurement machine
  iuno-results/20261217-091138-48f6e81                ONLINE_RETAIL_II_QTY, measurement machine
  iuno-results/20261218-232731-36c1a49                FIFA, measurement machine
  The three measurement-machine trees ran run_quantity_uncertainty_heavy.sh at a commit whose
  core/ equals 1c98f29; it differs from 41c8e6c only by the --cells and --bootstrap-from options,
  and a split grid reproduces the full grid to the last digit (checked on SIGN, 4/4 rows).

Command:
  python3 tools/summarize_quantity_uncertainty.py results-invariant/uncertainty_2026-12-15 \
      iuno-results/20261216-084049-1c98f29 iuno-results/20261217-091138-48f6e81 \
      iuno-results/20261218-232731-36c1a49 --out results-invariant/uncertainty_all_2026-12-19 \
      --greedy $(cat results-invariant/uncertainty_all_2026-12-19/greedy_inputs.txt)

bootstrap.csv covers the eight light databases only (the bootstrap was not run on the three large
ones); read the limits in results-invariant/uncertainty_2026-12-15/README.txt before quoting it.

detail/ (2026-12-19): certified pairs per cell with the realised and theoretical range ratio, bias and
spread of AU'/AU - 1, the n_eff prediction per level and every combination outside [0.85, 1.15], and
tied pairs of the fixed set. Read from the stored draws, nothing mined again:
  python3 tools/summarize_uncertainty_detail.py --grid results-invariant/uncertainty_2026-12-15 \
      iuno-results/20261216-084049-1c98f29 iuno-results/20261217-091138-48f6e81 \
      iuno-results/20261218-232731-36c1a49 --contributions results-invariant/au_contributions_2026-12-19 \
      --out results-invariant/uncertainty_all_2026-12-19/detail
  python3 tools/summarize_uncertainty_detail.py --self-test   (6 cases)
The certified count is recomputed from au_unperturbed, r_lo and r_hi and equals the stored count in
all 17600 draws; summed over the draws it is 9,648,729.
