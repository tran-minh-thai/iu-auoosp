Miner versus exhaustive evaluation, 2026-12-08.
Command: java -cp core/target/iuoo-miner-0.1.0-SNAPSHOT.jar iuauoosp.cli.RunMinerVersusExhaustive --out <dir>   (seed 20261208)
Code: commit aa053015b0a1a7c91984368b5d26c19056a26ecd with uncommitted changes in core/src/main/java/iuauoosp/{cli,compare,probe} (working tree not clean when run).
main_run/    one row per (setting, variant, database); summary.csv; failures.txt (mismatching configurations)
injected_faults/  the same harness against a mutated reference or a mutated copy of the miner; each must report mismatches.

After the fix (ThresholdRaiser no longer offers values <= 0): main_run_after_fix/ reports 0 mismatching configurations of 4204 (main_run/ is the run before the fix: 90).
fix_differential_real_data/checksums_before_after.tsv: result_checksum of the old and new classes on 11 databases x k in {10,100}, threshold raising on (RunScenario default): 22/22 equal.
