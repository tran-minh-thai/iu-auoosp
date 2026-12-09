Work counters of the end-to-end ranking with and without the rank-invariance certificate.

Command (one run per database, counters only, no time column):
  IUOO_RESULTS_DIR=<this tree> bash run.sh certified-ranking <database>
Defaults: pool-k 100 (top of the external-only ranking), top 20, gap [0,2], span [2,8],
maximum pattern length 4. Databases: the eleven of the threshold-miss runs.

Arms: direct (weighted exact selector on every candidate); certified-occurrence (enumerate,
cardinality selector, occurrence-extreme and mean-and-deviation bracket, weighted selector only
for undecided candidates); certified-extrema (extremes only, no selector for the bracket);
certified-item (item-level bracket, no enumeration for the bracket). Every arm returned the
direct arm's top-20 weighted values on all eleven databases (44/44 comparisons). With the
comparison widened on purpose (--inject-fault) the run stops on DNA1_gnomad and SIGN.

Counters are work units, not time. The runs were made on a working tree with the new runner
uncommitted; code_sha256 in each run_meta.json identifies the code.
