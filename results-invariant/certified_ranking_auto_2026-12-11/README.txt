Work counters of the end-to-end ranking with the adaptive arm (certified-auto).

Command (one run per database, counters only, no time column), code commit 6b02948, clean tree:
  IUOO_RESULTS_DIR=<local directory> bash run.sh certified-ranking <database>
Written to a local directory and copied here: a run written directly into the synchronised
folder read back empty.

Arms: direct, certified-occurrence, certified-extrema, certified-item, certified-auto.
certified-auto brackets 5 top-ranked and 5 other candidates with the item-level bracket, tests
the 35 probe pairs the way the certificate does, and runs certified-item when at least 25% of
them are decided, direct otherwise. Both branches are exact.

Result over the eleven databases (five arms each, 55 comparisons): every arm returned the direct
arm's top-20 weighted values. The probe chose the certificate on DNA1_gnomad (25 of 35 pairs
decided; 34,613 occurrences enumerated against 89,990 for direct) and direct on the other ten
(0 of 35 on nine, 3 of 35 on ONLINE_RETAIL_II_QTY). The decided share over the whole cut in the
first counters run was 0.89 on DNA1_gnomad, 0.08 on ONLINE_RETAIL_II_QTY and 0 on the rest, so
the threshold was fixed on those eleven databases; this is not an out-of-sample check.

Two further checks, not kept as runs: forcing the threshold to 0 on SIGN made auto use the
certificate and forcing it above 1 on DNA1_gnomad made it use direct; both returned the direct
arm's top-20 values.
