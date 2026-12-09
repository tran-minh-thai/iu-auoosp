External-utility sensitivity of the quantity CV and of the full-model versus quantities-forced-to-one ranking.
Counts only (no time or memory columns); any machine gives the same values.

Transactional databases (BMS1, SIGN, FIFA, ONLINE_RETAIL_II_ALL): the shared release stores the
generator's own profits and quantities. The "recovered" variant discards that split and rebuilds it
the way tools/spmf_to_internal.py does (utility = gcd of the observed products u*q, quantity = product
/ utility). Every product is preserved (checked position by position in the tool).
Genomic databases (five): "weights_seed1..3" replace the four external utilities by random draws in
1..10 (random.Random(seed) per item); "weights_equal" sets all four to 1.

Reproduce, from the repository root after building core/ and fetching the datasets:
  bash tools/run_external_utility_sensitivity.sh <work-dir>
  python3 tools/summarize_external_utility_sensitivity.py <work-dir>
  python3 tools/external_utility_variants.py --self-test

Layout: runs/<database>/<variant>/{table,ranking}/... (RunDatasetTable and RunRankingExport output),
variants/*.json (exact-split report per database, utility vectors per genomic database),
summary.csv (one row per database, variant, k; deltas against the original).
Variant data files are not stored; the tool regenerates them byte for byte.
