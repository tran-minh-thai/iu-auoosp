# IU-AUOOSP

Sound and complete mining of one-off average-utility sequential patterns, where each
position carries a measured quantity (an internal utility) and the average utility of a
pattern is a **maximum** over admissible occurrence sets.

Two premises come from this line of work rather than from here: the one-off condition,
under which two occurrences conflict if they share any position, and an internal utility
that varies by position rather than by item. What is new is asking for the *best*
admissible occurrence set, and showing why that question has to be asked. Published
measures in this line sum over whatever set the traversal returned, and their selection
routine does not take the utilities as an argument, so it cannot choose by weight. Once
positions carry different quantities, occurrence selection becomes a maximum-weight
problem over pairwise position-disjoint sets rather than a traversal.

The one-off condition is stronger than the *non-overlapping* condition of the same line,
which forbids two occurrences from sharing a position only at the same index. That
difference is not cosmetic here: with equal-valued occurrences both conditions give a
count and the weaker one is preferable, but with per-position quantities the weaker
condition can credit a pattern with more utility than the sequence contains.

## Licence

MIT, see [`LICENSE`](LICENSE). What the experiments need from other authors'
repositories is downloaded rather than included; see the section on third-party
material at the end of this file.

## What is here

<!-- layout:begin -->
| entry | contents |
|---|---|
| `core/` | the miner in Java: model, occurrence enumeration, selectors, upper bounds, top-k search, and one runner per experiment (`core/src/main/java/iuauoosp/cli`) |
| `tools/` | Python helpers: dataset converters and generators, the independent ILP cross-check, the checks this README mentions, and their self-tests |
| `datasets/` | committed dataset trees, `pull.sh` for the shared release, `fetch_upstream.sh` for the baseline authors' data; see [`datasets/README.md`](datasets/README.md) |
| `scenarios/` | the scenario registry `scenarios.yaml` and scripts that run or collect scenarios |
| `third_party/` | notices for third-party material, and the HAOP-Miner reference excerpt used by one test |
| `iuno-results/` | measurement results: every timing quoted from this code comes from here |
| `results-invariant/` | counts and data properties, which do not depend on the machine |
| `results-probe/` | development-machine runs: counters only, never quoted as timings |
| `run.sh` | builds the code and runs one experiment on one dataset |
| `run_all_experiments.sh` | runs a set of experiments over a set of databases on the measurement machine |
| `run_traversal_baseline.sh`, `run_rna_ablation.sh`, `run_rpl7a_gate.sh`, `run_followup.sh`, `run_pending_sessions.sh` | measurement sessions: each pulls, builds, runs one session, checks what it wrote and publishes it |
| `run_iuoo_ablation_all.bat` | the Windows helper one measurement machine used for the ablation campaign |
| `push_results.sh` | publishes a finished results directory under `iuno-results/` |
| `MEASUREMENT_RUNBOOK.md` | what the measurement machine runs next, and how to check it |
| `RESULTS_INDEX.tsv` | one row per run across the three results trees (generated) |
| `UNTRACEABLE_RUNS.tsv` | runs written before the runner recorded a commit or code digest |
| `COMMIT_MAP.tsv` | old to new commit ids for the history rewrite of 2026-09-25 |
| `LICENSE` | the MIT licence |
| `README.md` | this file |
<!-- layout:end -->

## Requirements

- JDK 17 or newer. The measurement runs use JDK 21.
- Maven 3.9, on `PATH` or unpacked into the checkout as `apache-maven-*/`, which git
  ignores.
- bash, `curl`, `tar`, and `shasum` or `sha256sum`. On Windows, Git Bash provides all
  of them.
- Python 3.10 or newer. The checks and most helpers need only the standard library;
  the few that need `numpy`, `pandas`, `matplotlib` or `pulp` list them in
  [`tools/requirements.txt`](tools/requirements.txt), pinned to versions with wheels
  for Python 3.10 to 3.13:

  ```
  python3 -m venv ~/.venvs/iu-auoosp
  ~/.venvs/iu-auoosp/bin/python -m pip install -r tools/requirements.txt       # macOS, Linux
  ~/.venvs/iu-auoosp/Scripts/python -m pip install -r tools/requirements.txt   # Windows, Git Bash
  ```

## Setting up a machine

Timings come from a Windows measurement machine; development and probes run on macOS.
Scripts are always started through the interpreter (`bash script.sh`), so no `chmod`
and no PowerShell execution-policy change is needed. The package ids, the download
URL and the checksum below were checked against their sources on 2026-09-27; the
Windows-only commands of step 5 have not been run by this repository's own tests.

### Windows (measurement machine; Git Bash unless marked PowerShell)

1. Tools (PowerShell):

   ```
   winget install --id Git.Git -e
   winget install --id Microsoft.OpenJDK.21 -e
   winget install --id Python.Python.3.12 -e
   winget install --id GitHub.cli -e
   ```

2. Access, while the repository is private:

   ```
   gh auth login
   gh auth setup-git
   ```

3. Clone and data. The two settings keep line endings and file modes from making
   the tree look modified, which the measurement wrappers refuse:

   ```
   git clone -c core.autocrlf=input -c core.fileMode=false https://github.com/tran-minh-thai/iu-auoosp.git /c/iu-auoosp
   cd /c/iu-auoosp && bash datasets/pull.sh
   ```

4. Maven 3.9.16 inside the checkout, where git ignores it:

   ```
   cd /c/iu-auoosp && curl -fLO https://dlcdn.apache.org/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.zip
   sha512sum apache-maven-3.9.16-bin.zip
   powershell -Command "Expand-Archive apache-maven-3.9.16-bin.zip -DestinationPath ."
   PATH="/c/iu-auoosp/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean
   ```

   The checksum must be
   `ed41650d42485cfc243fad22158caf9cbb5dc408ce7a09ddb94dd42a019de929ca43065bfa450612cf12bf78b5cafa3884b96c090de326ff590448c933454af3`.
   Once dlcdn drops this release, the same file is at
   <https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip>.

5. Before each measurement campaign (PowerShell, as administrator):

   ```
   powercfg /setactive SCHEME_MIN
   powercfg /change standby-timeout-ac 0
   powercfg /change hibernate-timeout-ac 0
   Add-MpPreference -ExclusionPath "C:\iu-auoosp"
   ```

   Then pause Windows Update for the length of the campaign (Settings, Windows
   Update, Pause updates), keep the machine on mains power, close other
   applications, and run one session at a time, never in the background.

6. Running and publishing: [`MEASUREMENT_RUNBOOK.md`](MEASUREMENT_RUNBOOK.md) holds the
   next command. The session wrappers (`run_*.sh`) publish their results themselves
   once their check passes; `run_all_experiments.sh` does not, and its results are
   published with `bash push_results.sh <results-directory>`. Stopping with Ctrl+C
   and repeating the same command resumes: runs that already produced results are
   refused (exit code 6), a run interrupted halfway is run again.

### macOS (development; probe runs only, never timings)

```
brew install git openjdk@21 maven python@3.12 gh
gh auth login
gh auth setup-git
git clone https://github.com/tran-minh-thai/iu-auoosp.git ~/work/iu-auoosp
cd ~/work/iu-auoosp && bash datasets/pull.sh
python3.12 -m venv ~/.venvs/iu-auoosp && ~/.venvs/iu-auoosp/bin/python -m pip install -r tools/requirements.txt
bash run.sh build clean
```

Keep the checkout and the virtual environment outside any cloud-synced folder.

## Build

```
bash run.sh build
```

That checks the source before it calls Maven, and refuses to build if the check
fails; `bash run.sh build clean` passes `clean` through. Calling `mvn` directly
still works and still skips the check, which is why every "not built" message
here names `run.sh build` instead.

## Get the data

```
bash datasets/pull.sh                       # the shared release, into datasets/
bash datasets/fetch_upstream.sh             # the baseline authors' own, from their repository
```

`pull.sh` downloads a release of
<https://github.com/tran-minh-thai/huspm-datasets>, verifies it against the
manifest published with that same release, and converts it to the two-file format
this loader reads. Pass a tag to pin a version:
`bash datasets/pull.sh v1.1.1-seed42-lognormal`. Those databases are not committed;
everything else the experiments read is, under `datasets/`.

Two of the shared databases carry itemsets holding several items, and the data
supplies no order inside an itemset. The converter applies one and says so, and
results on those two are comparable only to results that state the same rule.

Four generated families under `datasets/tierD/` are rebuilt by the generators in
`tools/`, which reproduce the committed files byte for byte:

```
python3 tools/gen_alphabet_axis.py      # datasets/tierD/alpha_axis
python3 tools/gen_cv_len_grid.py        # datasets/tierD/cvlen
python3 tools/gen_cv_len_seeds.py       # datasets/tierD/cvlen_seeds
python3 tools/gen_tail_axis.py          # datasets/tierD/tail_axis
```

[`datasets/README.md`](datasets/README.md) lists every tree, what it holds, and which
of them can be regenerated.

## Run an experiment

```
bash run.sh                       # list experiments and available datasets
bash run.sh internal-utility-gate ONLINE_RETAIL_II_QTY
bash run.sh ranking-invariance SIGN --k 40
```

Every experiment `run.sh` knows, with the command that runs it (generated from
`run.sh` and the runners):

<!-- generated:experiments:begin -->
| experiment | runner class | what it answers | command |
|---|---|---|---|
| `correctness` | `RunCorrectness` | generates its own inputs | `bash run.sh correctness` |
| `internal-utility-gate` | `RunGate` | does internal utility change the ranking | `bash run.sh internal-utility-gate <dataset>` |
| `non-overlap-baselines` | `RunNonOverlapBaselines` | baselines sharing the conflict relation | `bash run.sh non-overlap-baselines <dataset>` |
| `degeneracy` | `RunDegeneracy` | uniform quantities collapse to their formula | `bash run.sh degeneracy <dataset>` |
| `support-ranking` | `RunSupportRanking` | average utility against support | `bash run.sh support-ranking <dataset>` |
| `bound-tightness` | `RunBoundTightness` | how tight the upper bounds are | `bash run.sh bound-tightness <dataset>` |
| `ablation` | `RunAblation` | flags that must preserve the result set | `bash run.sh ablation <dataset>` |
| `method-comparison` | `RunMethodComparison` | configurations giving different answers | `bash run.sh method-comparison <dataset>` |
| `parameter-sensitivity` | `RunParameterSensitivity` | dependence on parameter choices | `bash run.sh parameter-sensitivity <dataset>` |
| `scalability` | `RunScalability` | size and sequence-length axes | `bash run.sh scalability <dataset>` |
| `worst-case` | `RunWorstCase` | generates its own inputs | `bash run.sh worst-case` |
| `phase-breakdown` | `RunPhaseBreakdown` | where the time goes | `bash run.sh phase-breakdown <dataset>` |
| `threshold-miss` | `RunThresholdMiss` | patterns lost at a utility threshold | `bash run.sh threshold-miss <dataset>` |
| `ranking-invariance` | `RunRankingInvariance` | the invariance certificate | `bash run.sh ranking-invariance <dataset>` |
| `rank-shift` | `RunRankShift` | which patterns move, and why | `bash run.sh rank-shift <dataset>` |
| `bound-criterion` | `RunBoundCriterion` | is the a priori bound usable | `bash run.sh bound-criterion <dataset>` |
| `regime-probe` | `RunProbes` | which regime makes the gap large | `bash run.sh regime-probe <dataset>` |
| `adaptive-selector` | `RunAdaptiveSelector` | adaptive selector, three exact routes | `bash run.sh adaptive-selector <dataset>` |
| `external-baseline` | `RunExternalBaseline` | comparison against an external baseline (TKUS) | `bash run.sh external-baseline <dataset>` |
| `dataset-profile` | `RunDatasetTable` | size, alphabet, quantity spread, roughness | `bash run.sh dataset-profile <dataset>` |
| `traversal-baseline` | `RunTraversalBaseline` | queue-traversal baseline: time and memory vs k, span, size | `bash run.sh traversal-baseline <dataset>` |
<!-- generated:experiments:end -->

Repeating a run that has already been done -- same experiment, same flags, same
data, same code -- is refused with exit code 6, because it only produces a second
number for a question already answered. Set `IUOO_FORCE=1` when the repetition is
the point, as in a stability check.

### Every scenario

The scenario registry, `scenarios/scenarios.yaml`, names each question the code was
used to answer and the runner that answers it. How to run each one (generated from
the registry):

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

## Result files

Each run writes `<tree>/<run_id>/` containing:

| file | contents |
|---|---|
| `raw_results.csv` | one row per measured cell: the configuration first, then the work counters (candidates, occurrences, selector calls, nodes), then timing and memory where the tree allows them |
| `run_meta.json` | the manifest of the run: command line, JVM version and arguments (the heap limit among them), operating system, host, processors, the git commit and whether the working tree was clean, SHA-256 digests of the input data and of the compiled classes, the run key, the result of the source check, and the runner's own parameters |

A suite run (`run_all_experiments.sh`) adds `suite_<time>/` next to its runs:

| file | contents |
|---|---|
| `environment.md` | machine, cores, operating system, JVM, heap, repetitions, results directory, start time, operator, whether the machine was declared free, and the load at the start |
| `runs.tsv` | the exit code of every (experiment, database) the suite started |
| `output.log` | everything the runs printed |

Which tree a run writes to depends on who is running. The measurement machine names
its own with `IUOO_RESULTS_DIR`, and its results are published under `iuno-results/`
by `push_results.sh`, each publish in its own directory
`iuno-results/<UTC time>-<short commit>` (publishes made before 2026-09-26 carry the
time only). Nothing published is ever overwritten: `push_results.sh` refuses, with
exit code 8, a run that is already under `iuno-results/`. A run that names no tree
writes to `results-probe/`, and the script says so on the way past: a destination
nobody chose is a probe, not a measurement. Counts that do not depend on the machine
live in `results-invariant/`.

Each tree declares its role in its own `.artifact-tree` marker, and the tools read
that line rather than inferring anything from the directory name. A tree with no
declared role is refused, because guessing is how a probe number reaches a timing
table.

### Reading the results without walking the trees

`RESULTS_INDEX.tsv` has one row per run across all three trees: which tree and
role, the scenario and databases it touched, how many rows it wrote, whether any
column is a timing, and the commit, code digest, data digest, JVM and heap it
ran under. It is generated, not edited:

```
python3 tools/inventory_results.py --out RESULTS_INDEX.tsv
```

Running the same tool with no arguments checks the trees instead of writing, and
exits non-zero on any of seven findings: a run stored twice, a `run_meta.json`
no reader parses, a run with no provenance that is not declared in
`UNTRACEABLE_RUNS.tsv`, an index that has drifted from the trees, an exemption
matching no run, a timing column in a tree whose role forbids one, and a
scenario name in neither registry. Each finding prints its denominator, so a
count of zero can be told apart from a count over nothing.

`UNTRACEABLE_RUNS.tsv` declares the runs written before the runner recorded a
commit or a code digest. They are named by content digest rather than by run id,
so a new run cannot inherit an old exemption, and none of them carries a timing
column -- which is why they cannot be the source of any number in a paper.

`tools/consolidate_results.py` repairs the two faults that are mechanical: the
same run stored under several results-push parents, and metadata written on
Windows with unescaped backslashes. It writes nothing without `--apply`, only
touches duplicate groups whose copies are byte-identical, and verifies each
metadata repair changed backslashes and nothing else.

## Default parameters

Defaults differ per experiment, so pass the values you want explicitly rather than
relying on them. Whatever a run used is recorded in its `run_meta.json`, which is
the copy to trust when reading a result later.

Constants that change what a run reports, beyond the command-line flags (generated
from the source):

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

Every flag each runner reads, with its default (generated from the runners). A
`--repetitions` default of `0` leaves the count to the tiered rule in the table above.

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
<summary>`regime-probe` (RunProbes): 16 flags</summary>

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

These sections are regenerated from the source, and checked against it:

```
python3 tools/readme_tables.py            # rewrite them
python3 tools/readme_tables.py --check    # exit 1 if this file and the source disagree
```

## Reproducing the experiments

Correctness first, since it needs no data:

```
bash run.sh correctness
```

It checks the window dynamic program against an exhaustive oracle, and exports
instances for the independent ILP cross-check in `tools/check_ilp.py`.

The source itself is checked too:

```
python3 tools/check_source_english.py
python3 tools/check_source_english.py --rev HEAD
python3 tools/check_source_english.py --staged
python3 tools/check_source_english.py --self-test
```

Published source is English-only and names objects rather than numbering them, so
a comment, a printed line or a column name must not carry a section, equation,
figure or theorem number from the paper: that numbering is a separate number space
and a reference into it dies silently when the paper is renumbered. The check exits
non-zero on either, and prints how many files it scanned so that a clean report
cannot be confused with a report over nothing. The self-test injects one fault of
each kind and fails unless every one is caught.

It reads the working tree by default and a commit with `--rev`, and says which
one it read. `run.sh build` and `run_all_experiments.sh` require **both** to
pass: the working tree because that is what gets compiled and run, and `HEAD`
because a violation already committed is on its way out whether or not the copy
on disk has been fixed. `push_results.sh` reads `HEAD` alone, since what sits on
disk is not what the push carries.

One consequence is deliberate: once a violation is committed, the build refuses
even after you fix the file, until the fix is committed too. Commit it, or set
`IUOO_SKIP_SOURCE_CHECK=1` for the case where that is not possible — the suite
records in `environment.md` which of the two happened.

A pre-commit hook catches it one step earlier:

```
bash tools/install_hooks.sh
```

The hook reads the **index** — what the commit will record — and neither the
working tree nor `HEAD`. Not the working tree, because an unstaged edit is not
being committed. Not `HEAD`, and this one matters: a hook on `HEAD` would refuse
the very commit that fixes `HEAD`, which is the one way out of the build gate's
refusal above. Bypass a single commit with `git commit --no-verify`.

Installing is a per-clone step and always will be: git keeps hooks under `.git/`,
which is not part of what a clone carries. The installer sets `core.hooksPath`
and then runs the hook once so that "installed" means "observed to fire". The
hook is a convenience for whoever installs it; the gates in `run.sh`,
`run_all_experiments.sh` and `push_results.sh` are what actually hold.

Then, on any dataset:

```
bash run.sh internal-utility-gate <dataset>   # does quantity change the ranking
bash run.sh bound-tightness      <dataset>    # how much the bounds prune
bash run.sh ablation             <dataset>    # flags that must not change the result
bash run.sh ranking-invariance   <dataset>    # the invariance certificate
bash run.sh bound-criterion      <dataset>    # whether the a priori bound is usable
```

A timing comparison against MAUE-Miner was made during development with a Java port
of the authors' code. That code is published without a licence, so the port is not
distributed here; see [`third_party/maue/NOTICE.md`](third_party/maue/NOTICE.md).

## The whole suite at once

```
IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_DEDICATED_MACHINE=1 \
    bash run_all_experiments.sh
```

Runs every timing experiment across the databases named in the script, writes the
machine, JVM, memory settings and load into `environment.md` next to the results,
and logs the exit code of every run. `IUOO_DATABASES` and `IUOO_EXPERIMENTS` narrow
it to a subset for a dry run first; the databases `pull.sh` fetches are all valid
values.

**Pin `IUOO_ABLATION_ARMS` explicitly, or leave it unset deliberately.** An empty
value means "every arm", a list means "only these", and the runner reports which
arms it skipped in `arms_skipped`. A value left over in the shell from an earlier
command silently narrows the ablation, and a four-arm table looks exactly like a
complete one until that field is read. A whole campaign was lost this way: check
`arms_measured` against the row count of `raw_results.csv` before quoting anything
from an ablation run.

It refuses to start in seven cases, each with its own exit code: the machine has
not been declared free (10), no JDK 17 (11), not built (12), the results
directory is inside a cloud-sync folder (13), a database is missing (14), the
source check fails (15), or the source check cannot run because there is no
`python3` (16). The last two are separate codes because "not publishable" and
"not checked" call for different actions, and `environment.md` records which of
the two happened next to the results.

The first of those is a declaration, not a detection. Nothing inside the script
can tell reliably whether the machine is busy, and a check that quietly fails to
notice is worse than one that asks.

The measurement machine runs sessions from
[`MEASUREMENT_RUNBOOK.md`](MEASUREMENT_RUNBOOK.md), each through its own
`run_*.sh` wrapper, which pulls, builds, measures, checks what it wrote and then
publishes it with `push_results.sh`.

## Timing results

Timing figures produced on a machine that is doing anything else are not
measurements. Four rules apply to every performance claim made with this code, and
the runners enforce or report all four:

1. Claim nothing when the separation verdict is not `SEPARATED`.
2. At least five repetitions for any effect below 10%.
3. Compare arms **within one JVM**; before-and-after across separate launches is not
   admissible. The same code has measured 3787 ms and 4743 ms across launches.
4. One arm per JVM for effects below roughly 20%.

Below a 10% floor the only admissible instrument is a sign test across
configurations, which `TimingProtocol` provides.

Work counts — candidates generated, occurrences enumerated, selector calls — are
machine-invariant and can be compared across machines. Wall-clock columns cannot.

## Layout of `core`

| package | role |
|---|---|
| `model` | sequences, patterns, occurrences, constraints |
| `io` | the internal file format |
| `index` | position dictionary |
| `occurrence` | occurrence enumeration and pattern join |
| `select` | occurrence selectors, including the exact window dynamic program and the queue traversal of HAOP-Miner |
| `bound` | upper bounds used for pruning |
| `miner` | top-k search and its configuration |
| `measure` | the average-utility measure |
| `compare` | ranking comparison (Jaccard, Kendall tau-b) |
| `instrument` | timing protocol, memory meter, counters, run metadata, result writer |
| `baseline` | adapters for external baselines |
| `cli` | one entry point per experiment |

## Tests

```
cd core && mvn -q test
```

The suite includes a control whose answer is known in advance: a comparison of a
ranking against itself must report perfect agreement. That control is what caught a
wrong tau-b denominator which no run on real data could expose, because the bug only
bites when a pair of patterns ties in both score vectors.

The Python checks carry their own fault-injection suites, and each fails unless every
injected fault is caught:

```
python3 tools/check_source_english.py --self-test
python3 tools/readme_tables.py --self-test
python3 tools/test_inventory_results.py
python3 tools/test_check_artifact_metadata.py
python3 tools/test_history_gate.py
python3 tools/test_analyze_suite.py
python3 tools/test_emit_missing_runs.py
```

## Commit identifiers recorded in results

The history of this repository was rewritten twice: on 2026-09-25, to remove a path
into a temporary directory from 96 artifact files, and on 2026-11-28, before it was
made public, to remove machine paths and material from a repository without a
licence (see the next section). The `git_commit` field of results written before a
rewrite holds an old identifier; `COMMIT_MAP.tsv` (`old_commit<TAB>new_commit<TAB>subject`)
maps every old identifier from either rewrite to the commit of the current history.

## Third-party material

<https://github.com/wuc567/Pattern-Mining> publishes no licence, so no code or curated
data from it is redistributed here. The one exception is factual: the genome
sequences under `datasets/nettree/` (COV, DNA1 to DNA3, SARS2, VIRUS1, VIRUS2 and the
databases built on them) were converted from the sequence files in HANP-Miner's
`DataSet` folder at commit `e39c27e`. They are segments of public reference genomes
(COV is the SARS-CoV-2 reference NC_045512.2, 29,903 bases); the quantities on them
come from the public depth tracks named in `datasets/coverage/`. Everything else the
experiments need from that repository is downloaded and converted by scripts here:

- `baby` (HANP-Miner's `DataSet/baby.txt`, pinned): `python3 tools/build_baby.py`
  rebuilds `datasets/nettree/baby*` byte for byte (checked against the files the
  results were measured on).
- the MAUE-Miner datasets `SDB2` to `SDB8`: `bash datasets/fetch_upstream.sh`.
- HAOP-Miner's `common.py`, which `third_party/haop/rf_probe.py` calls unmodified;
  see [`third_party/haop/NOTICE.md`](third_party/haop/NOTICE.md).

The MAUE-Miner Java port used during development is not distributed; see
[`third_party/maue/NOTICE.md`](third_party/maue/NOTICE.md).
