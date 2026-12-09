# Reference

Generated from the source and checked against it (`python3 tools/readme_tables.py --check`);
regenerate with `python3 tools/readme_tables.py`. A run records the values it used in its
`run_meta.json`, which is the copy to trust when reading a result.

## Scenarios

The registry `scenarios/scenarios.yaml` names each question the code answers and the runner
that answers it.

<!-- generated:scenarios:begin -->
| scenario | runner | how to run it |
|---|---|---|
| `SC1` | `iuauoosp.cli.RunCorrectness` | `bash run.sh correctness` |
| `SC2` | `iuauoosp.cli.RunProbes` | `bash run.sh regime-probe <dataset>` |
| `SC3` | `iuauoosp.cli.RunGate` | `bash run.sh internal-utility-gate <dataset>` |
| `SC4` | `iuauoosp.cli.RunNonOverlapBaselines` | `bash run.sh non-overlap-baselines <dataset>` |
| `SC5` | `iuauoosp.cli.RunDegeneracy` | `bash run.sh degeneracy <dataset>` |
| `SC6` | `iuauoosp.cli.RunSupportRanking` | `bash run.sh support-ranking <dataset>` |
| `SC7` | `iuauoosp.cli.RunBoundTightness` | `bash run.sh bound-tightness <dataset>` |
| `SC8` | `iuauoosp.cli.RunAblation` | `bash run.sh ablation <dataset>` |
| `SC9` | `iuauoosp.cli.RunMethodComparison` | `bash run.sh method-comparison <dataset>` |
| `SC10` | `iuauoosp.cli.RunParameterSensitivity` | `bash run.sh parameter-sensitivity <dataset>` |
| `SC11` | `iuauoosp.cli.RunScalability` | `bash run.sh scalability <dataset>` |
| `SC12` | `iuauoosp.cli.RunWorstCase` | `bash run.sh worst-case` |
| `SC13` | `iuauoosp.cli.RunPhaseBreakdown` | `bash run.sh phase-breakdown <dataset>` |
| `SC14` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC15` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC16` | `iuauoosp.cli.RunRankingMargin` | `java -Xmx8g -cp core/target/classes iuauoosp.cli.RunRankingMargin --sequences <sequences> --utilities <utilities>` |
| `SC17` | `iuauoosp.cli.RunAdaptiveSelector` | `bash run.sh adaptive-selector <dataset>` |
| `SC34` | `iuauoosp.cli.RunAblation` | `bash run.sh ablation <dataset>` |
| `SC35` | `iuauoosp.cli.RunThresholdMiss` | `bash run.sh threshold-miss <dataset>` |
| `SC36` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC37` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC41` | `iuauoosp.cli.RunRankShift` | `bash run.sh rank-shift <dataset>` |
| `SC42` | `iuauoosp.cli.RunBoundCriterion` | `bash run.sh bound-criterion <dataset>` |
| `SC48` | `iuauoosp.cli.RunTraversalBaseline` | `bash run.sh traversal-baseline <dataset>` |
| `SC47` | `tools/audit_complexity_claims.py` | `python3 tools/audit_complexity_claims.py` |
| `SC46` | `iuauoosp.cli.RunRepeatedItemReach` | `java -Xmx8g -cp core/target/classes iuauoosp.cli.RunRepeatedItemReach --sequences <sequences> --utilities <utilities>` |
| `SC45` | `iuauoosp.cli.RunConditionRanking` | `java -Xmx8g -cp core/target/classes iuauoosp.cli.RunConditionRanking --sequences <sequences> --utilities <utilities>` |
| `SC44` | `tools/measure_soundness.py` | `python3 tools/measure_soundness.py` |
| `SC43` | `tools/measure_condition_separation.py` | `python3 tools/measure_condition_separation.py` |
| `SC40` | `iuauoosp.cli.RunExternalBaseline` | `bash run.sh external-baseline <dataset>` |
| `SC39` | `iuauoosp.cli.RunRankingInvariance` | `bash run.sh ranking-invariance <dataset>` |
| `SC38` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC18` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC19` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC20` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC21` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC22` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC25` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC26` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC30` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC32` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC33` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `JOIN-DEPTH` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `MATCHING-CROSSOVER` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `LP-GAP` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `QUANTITY-STRUCTURE` | `none` | not runnable here: a record of runs, see its entry in the registry |
| `SC2-PROBE4` | `none` | not runnable here: a record of runs, see its entry in the registry |
<!-- generated:scenarios:end -->

## Constants that change what a run reports

<!-- generated:constants:begin -->
| where | value | what it decides |
|---|---|---|
| `run.sh` | `-Xmx8g` | heap limit of every JVM that run.sh starts |
| `run_all_experiments.sh` | `IUOO_REPETITIONS=5` | timed repetitions per configuration in a suite run, unless overridden |
| `TimingProtocol.BETWEEN_INVOCATION_FLOOR` | `0.10` | relative difference below which two timings are BELOW_RESOLUTION |
| `WmnosWindowDP.DEFAULT_MAX_TRACKED_POSITIONS` | `24` | the exact window dynamic program refuses to allocate more than 2^value states |
| `ExactSelectionPolicy.ATTAINABLE_FLOOR_PERCENT` | `8.0` | no loss tolerance (%) below this was attainable by greedy selection; the adaptive selector then takes the exact route |
| `RegimeProbes.DEFAULT_PAIR_COUNT_LIMIT` | `3000` | largest occurrence count for which a regime probe counts conflicting pairs; larger instances are skipped and counted |
| `NettreePythonAdapter.MAX_REPRESENTABLE_GAP` | `10_000` | largest gap bound the NetTree adapter hands to the Python baselines; a larger one is refused |
| `TimingProtocol.repetitionsFor` | under 1 s: 15; up to 10 s: 10; up to 120 s: 5; longer: 3 | timed repetitions chosen from the last warm-up, when no count is given |
| `TimingProtocol` separation | 2 standard errors | a difference must exceed this and the floor above to be SEPARATED |
<!-- generated:constants:end -->

## Runner flags and defaults

Defaults differ per experiment, so pass the values you want explicitly. A `--repetitions`
default of `0` leaves the count to the tiered rule in the constants table.

<!-- generated:defaults:begin -->
<details>
<summary>`ablation` (RunAblation): 16 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `20` |
| `--max-pattern-length` | `4` |
| `--matching2-min-span` | `8` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--arms` | `""` |
| `--arm-budget-multiplier` | `"1000"` |

</details>

<details>
<summary>`adaptive-selector` (RunAdaptiveSelector): 13 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k-values` | `"50"` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>`bound-criterion` (RunBoundCriterion): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `40` |
| `--max-pattern-length` | `3` |
| `--label` | `""` |

</details>

<details>
<summary>`bound-tightness` (RunBoundTightness): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--max-pattern-length` | `3` |
| `--k` | `20` |
| `--label` | `""` |

</details>

<details>
<summary>`certified-ranking` (RunCertifiedRanking): 16 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results-probe"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pool-k` | `100` |
| `--top` | `20` |
| `--max-pattern-length` | `4` |
| `--inject-fault` | `switch, off unless given` |
| `--cell-budget-minutes` | `60` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |

</details>

<details>
<summary>RunConditionRanking (run with java directly): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-max` | `0` |
| `--gap-min` | `0` |
| `--span-min` | `1` |
| `--span-max` | `8` |
| `--k-values` | `"10,20,50"` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>`correctness` (RunCorrectness): 5 flags</summary>

| flag | default |
|---|---|
| `--out` | `"results"` |
| `--trials` | `4000` |
| `--oracle-limit` | `20` |
| `--seed` | `"20260808"` |
| `--label` | `""` |

</details>

<details>
<summary>`dataset-profile` (RunDatasetTable): 12 flags</summary>

| flag | default |
|---|---|
| `--out` | `"results"` |
| `--candidate-sample` | `400` |
| `--seed` | `"20260808"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--max-pattern-length` | `4` |
| `--datasets` | `""` |
| `--sequences` | `required` |
| `--dataset` | `file name of --sequences, without .seq` |
| `--label` | `""` |

</details>

<details>
<summary>`degeneracy` (RunDegeneracy): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `50` |
| `--label` | `""` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>`external-baseline` (RunExternalBaseline): 15 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--baseline` | `"tkus"` |
| `--repetitions` | `5` |
| `--k` | `20` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--label` | `""` |
| `--max-pattern-length` | `4` |
| `--baseline-classes` | `"/tmp/tkus-classes"` |
| `--timeout-seconds` | `600` |

</details>

<details>
<summary>`internal-utility-gate` (RunGate): 15 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--real-quantities` | `switch, off unless given` |
| `--baseline-selector` | `""` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k-values` | `"10,20,50,100"` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>RunMatchingCrossover (run with java directly): 9 flags</summary>

| flag | default |
|---|---|
| `--out` | `"results"` |
| `--instances` | `300` |
| `--length` | `60` |
| `--seed` | `"20260807"` |
| `--spans` | `"4,6,8,10,12,14,16"` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--gap-max` | `the span of the cell being run` |

</details>

<details>
<summary>`method-comparison` (RunMethodComparison): 13 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k-values` | `"10,20,50,100"` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>RunMinerVersusExhaustive (run with java directly): 5 flags</summary>

| flag | default |
|---|---|
| `--out` | `"results"` |
| `--databases` | `150` |
| `--seed` | `"20261208"` |
| `--tie-mutation` | `"none"` |
| `--sweep` | `"false"` |

</details>

<details>
<summary>`non-overlap-baselines` (RunNonOverlapBaselines): 12 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pool-factor` | `10` |
| `--max-pattern-length` | `4` |
| `--k-values` | `"10,20,50"` |
| `--label` | `""` |

</details>

<details>
<summary>`parameter-sensitivity` (RunParameterSensitivity): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--k` | `20` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>`phase-breakdown` (RunPhaseBreakdown): 13 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--repetitions` | `7` |
| `--warmup` | `3` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `50` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>`regime-probe` (RunProbes): 17 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pattern-length` | `2` |
| `--oracle-limit` | `18` |
| `--max-patterns` | `4096` |
| `--pair-limit` | `3000` |
| `--pattern-source` | `"tuples"` |
| `--k` | `20` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |
| `--export-instances` | `""` |

</details>

<details>
<summary>`rank-shift` (RunRankShift): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `40` |
| `--max-pattern-length` | `3` |
| `--label` | `""` |

</details>

<details>
<summary>`ranking-export` (RunRankingExport): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k-values` | `"10,20,50,100"` |
| `--label` | `""` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>`ranking-invariance` (RunRankingInvariance): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `50` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>RunRankingMargin (run with java directly): 12 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pool-factor` | `4` |
| `--k-values` | `"20,50"` |
| `--label` | `""` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>RunRepeatedItemReach (run with java directly): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-max` | `0` |
| `--gap-min` | `0` |
| `--span-min` | `1` |
| `--span-max` | `8` |
| `--k` | `50` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>`scalability` (RunScalability): 11 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `50` |
| `--max-pattern-length` | `4` |
| `--label` | `""` |

</details>

<details>
<summary>RunScenario (run with java directly): 32 flags</summary>

| flag | default |
|---|---|
| `--scenario` | `required` |
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--out` | `"results"` |
| `--dataset` | `file name of --sequences` |
| `--quantities-to-one` | `switch, off unless given` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |
| `--algorithm` | `"IUOO-Miner"` |
| `--k` | `20` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `4` |
| `--selector` | `"WINDOW_DP"` |
| `--normalization` | `"BY_PATTERN_LENGTH"` |
| `--bound` | `"CANDIDATE_2"` |
| `--no-posdict` | `switch, off unless given` |
| `--no-raise` | `switch, off unless given` |
| `--no-incdp` | `switch, off unless given` |
| `--no-patternjoin` | `switch, off unless given` |
| `--no-reachable-extensions` | `switch, off unless given` |
| `--raising-max-pairs` | `1000` |
| `--no-matching2` | `switch, off unless given` |
| `--matching2-min-span` | `8` |
| `--count-crossing-pairs` | `switch, off unless given` |
| `--compare-greedy` | `switch, off unless given` |
| `--no-verify-bound` | `switch, off unless given` |
| `--max-pattern-length` | `10` |
| `--seed` | `"20260807"` |
| `--time-limit` | `"3600"` |

</details>

<details>
<summary>`selector-ladder` (RunSelectorLadder): 14 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--pool` | `500` |
| `--thresholds` | `12` |
| `--max-pattern-length` | `4` |
| `--max-sequence-length` | `0` |
| `--unbounded` | `"false"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--label` | `""` |

</details>

<details>
<summary>`support-ranking` (RunSupportRanking): 12 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pool-factor` | `10` |
| `--k-values` | `"10,20,50,100"` |
| `--label` | `""` |
| `--max-pattern-length` | `4` |

</details>

<details>
<summary>`threshold-miss` (RunThresholdMiss): 13 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--pool` | `500` |
| `--thresholds` | `12` |
| `--max-pattern-length` | `4` |
| `--selector` | `"greedy-earliest-finish"` |
| `--label` | `""` |

</details>

<details>
<summary>`traversal-baseline` (RunTraversalBaseline): 20 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results-probe"` |
| `--gap-min` | `0` |
| `--gap-max` | `2` |
| `--span-min` | `2` |
| `--span-max` | `8` |
| `--k` | `20` |
| `--max-pattern-length` | `4` |
| `--k-values` | `"10,20,50,100"` |
| `--span-max-values` | `"4,6,8,10"` |
| `--size-fractions` | `"0.2,0.4,0.6,0.8,1.0"` |
| `--positions-fractions` | `"0.2,0.4,0.6,0.8,1.0"` |
| `--axes` | `"k,span-max,size"` |
| `--cell-budget-minutes` | `60` |
| `--memory-sample-us` | `1000` |
| `--label` | `""` |
| `--warmup` | `3` |
| `--repetitions` | `0` |

</details>

<details>
<summary>`window-states` (RunWindowStates): 12 flags</summary>

| flag | default |
|---|---|
| `--sequences` | `required` |
| `--utilities` | `required` |
| `--dataset` | `file name of --sequences` |
| `--out` | `"results"` |
| `--k` | `20` |
| `--gap-max` | `2` |
| `--work-budget` | `"2000000000"` |
| `--span-max-values` | `"4,6,8,10,12,14,16,20,24,28"` |
| `--max-pattern-length` | `4` |
| `--length-values` | `"2,3,5,6"` |
| `--length-axis-span` | `8` |
| `--label` | `""` |

</details>

<details>
<summary>`worst-case` (RunWorstCase): 10 flags</summary>

| flag | default |
|---|---|
| `--out` | `"results"` |
| `--seed` | `"20260811"` |
| `--adversarial-alphabet` | `2` |
| `--adversarial-length` | `60` |
| `--instances` | `200` |
| `--max-pattern-length` | `3` |
| `--gap-max` | `2` |
| `--span-from` | `4` |
| `--span-to` | `32` |
| `--label` | `""` |

</details>
<!-- generated:defaults:end -->
