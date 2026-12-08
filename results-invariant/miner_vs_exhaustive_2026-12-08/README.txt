Miner versus exhaustive evaluation, 2026-12-08.
Command: java -cp core/target/iuoo-miner-0.1.0-SNAPSHOT.jar iuauoosp.cli.RunMinerVersusExhaustive --out <dir>   (seed 20261208)
Code: commit aa053015b0a1a7c91984368b5d26c19056a26ecd with uncommitted changes in core/src/main/java/iuauoosp/{cli,compare,probe} (working tree not clean when run).
main_run/    one row per (setting, variant, database); summary.csv; failures.txt (mismatching configurations)
injected_faults/  the same harness against a mutated reference or a mutated copy of the miner; each must report mismatches.

After the fix (ThresholdRaiser no longer offers values <= 0): main_run_after_fix/ reports 0 mismatching configurations of 4204 (main_run/ is the run before the fix: 90).
fix_differential_real_data/checksums_before_after.tsv: result_checksum of the old and new classes on 11 databases x k in {10,100}, threshold raising on (RunScenario default): 22/22 equal.

span_length_sweep/ (item D): the same harness with --sweep true, which replaces the fixed settings by the grid
span maximum in {2,3,4,5,6,8,10} x maximum pattern length in {2,3,4} (gap [0,2], span minimum 2, alphabet 2,
k = 8, sequences of at most 12 positions), 100 random databases per cell, four miner variants.
  java -Xmx4g -cp core/target/classes iuauoosp.cli.RunMinerVersusExhaustive --out <dir> --databases 100 --sweep true
The harness self-test (--tie-mutation reverse-tie, 20 databases per cell) reports 904 mismatching configurations
of 1672, so the harness rejects a wrong answer on this grid too.
