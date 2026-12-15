Uncertainty of the measured quantities: Monte Carlo propagation and the sequence bootstrap of the
quantities-versus-one ranking comparison, on the eight databases light enough for the development
machine (BMS1, SIGN, baby and the five biological databases). Counts and rank statistics only, no
time columns; any machine gives the same values. The three large databases (FIFA,
ONLINE_RETAIL_II_ALL, ONLINE_RETAIL_II_QTY) run on the measurement machine with
run_quantity_uncertainty_heavy.sh, the same grid and seeds.

Code: commit 41c8e6c. run_meta.json records tree MODIFIED because four result directories were
untracked when the runs started; no tracked file differed.

Runs:
  bash run_quantity_uncertainty.sh results-invariant/uncertainty_2026-12-15 200 normal,uniform 200 <databases>
  in three streams: SIGN; BMS1; baby COV_ivtcov COV_rna07w COV_rna24w DNA1_gnomad RPL7A_geuv.
  Grid: relative SD 1%, 5%, 10%, 20%; truncated normal (at 3 SD) and uniform; 200 draws per cell;
  seed 20261215; fixed set = unperturbed top-50; exact top-100 mined again on every draw.
  Bootstrap: 200 resamples of the sequences, resample 0 = the original database.

Summary (summary/):
  python3 tools/summarize_quantity_uncertainty.py results-invariant/uncertainty_2026-12-15 \
      --out results-invariant/uncertainty_2026-12-15/summary --greedy $(cat summary/greedy_inputs.txt)
  greedy_inputs.txt lists the non-overlap-baselines runs read for the HANP+IU-greedy arm; the
  ONLINE_RETAIL_II_QTY run of 2026-08-14 is left out because the run of 2026-08-16 repeats it.
  python3 tools/summarize_quantity_uncertainty.py --self-test   (10 cases)

Two limits, read before quoting summary/bootstrap.csv:
  - The five biological databases are single sequences: every resample is the original database
    (distinct_resamples = 1), so no sequence-bootstrap interval is defined for them.
  - On BMS1 and SIGN the resamples sit below the point value (mean minus point -0.03 to -0.10 in
    Kendall tau-b), and the percentile interval misses the point at k >= 50 on BMS1 and SIGN
    (columns *_point_inside). Resampling with replacement duplicates sequences, which shifts
    these top-k agreement statistics; the percentile interval is not a confidence interval here.
