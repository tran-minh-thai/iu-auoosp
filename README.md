# IU-AUOOSP

Code, data and results for top-k mining of one-off average-utility sequential patterns
with positional internal utility. Each position of a sequence carries a measured quantity,
so occurrences of a pattern differ in value. The utility of a pattern is the maximum over
sets of occurrences that share no position (the one-off condition) and satisfy the gap and
span constraints. The miner computes this maximum exactly, which takes polynomial time when
the span is bounded. Its upper bound holds for every extension of a pattern, so depth-first
top-k mining is complete.

## Requirements

- JDK 17 or newer (the measurements use JDK 21) and Maven 3.9.
- bash, `curl`, `tar`, and `shasum` or `sha256sum`; on Windows, Git Bash.
- Python 3.10 or newer. The checks use the standard library only; the helpers listed in
  [`tools/requirements.txt`](tools/requirements.txt) need its pinned packages.

## Quick start

```
git clone https://github.com/tran-minh-thai/iu-auoosp.git
cd iu-auoosp
python3 -m pip install -r tools/requirements.txt  # or inside a virtual environment
bash datasets/pull.sh                    # shared databases, checked against their release manifest
python3 tools/build_baby.py              # the baby database, built from HANP-Miner's file
bash run.sh build
bash run.sh correctness                  # exact selection against an exhaustive oracle, no data needed
bash run.sh internal-utility-gate ONLINE_RETAIL_II_QTY
```

`bash run.sh` with no arguments lists the experiments and the datasets found. On Windows,
clone with `-c core.autocrlf=input -c core.fileMode=false`.

## Data

- `datasets/pull.sh` downloads release `v1.2.1-measured-quantity` of
  <https://github.com/tran-minh-thai/huspm-datasets> and verifies it.
- The genome databases with measured quantities and the generated families are committed
  under `datasets/`, each tree with a `manifest.sha256`. [`datasets/README.md`](datasets/README.md)
  describes the trees and which of them can be regenerated.
- Data taken from other authors' repositories is downloaded, not stored (see the last section).

## Experiments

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
| `ranking-export` | `RunRankingExport` | full-model versus quantities-one ranking, with tie counts | `bash run.sh ranking-export <dataset>` |
| `selector-ladder` | `RunSelectorLadder` | queue traversal, greedy and exact interval selectors against the window DP | `bash run.sh selector-ladder <dataset>` |
| `window-states` | `RunWindowStates` | live and allocated window-DP states over span and pattern length | `bash run.sh window-states <dataset>` |
| `certified-ranking` | `RunCertifiedRanking` | end-to-end weighted top-k from external-only candidates, with and without the certificate | `bash run.sh certified-ranking <dataset>` |
<!-- generated:experiments:end -->

Each run writes `<results tree>/<run_id>/` with `raw_results.csv` (one row per configuration:
parameters, work counters, and timing where the tree allows it) and `run_meta.json` (command
line, JVM, operating system, host, git commit, SHA-256 of the input data and of the compiled
classes, and the runner's parameters). A run already made with the same command, data and code
is refused with exit code 6; `IUOO_FORCE=1` repeats it.

[`docs/REFERENCE.md`](docs/REFERENCE.md) lists the scenarios, the constants and every runner
flag with its default. [`docs/MEASUREMENT.md`](docs/MEASUREMENT.md) covers the measurement
machine, full suites and the rules for timing claims.

## Results

| tree | contents |
|---|---|
| `iuno-results/` | runs from the measurement machine; every timing comes from here |
| `results-invariant/` | counts and data properties, which do not depend on the machine |
| `results-probe/` | runs from the development machine; counters only, no timings |

`RESULTS_INDEX.tsv` has one row per run in the three trees; `python3 tools/inventory_results.py
--out RESULTS_INDEX.tsv` rebuilds it; without arguments the tool checks
the trees instead. `UNTRACEABLE_RUNS.tsv` lists early runs that recorded no commit; none of them
has a timing column.

The history was rewritten on 2026-09-25 and on 2026-11-28, before publication, to remove machine
paths and third-party material. Results written earlier record old commit ids in `git_commit`;
`COMMIT_MAP.tsv` maps each of them to the current commit.

## Repository layout

<!-- layout:begin -->
| entry | contents |
|---|---|
| `core/` | the miner in Java: model, occurrence enumeration, selectors, upper bounds, top-k search, and one runner per experiment (`core/src/main/java/iuauoosp/cli`) |
| `tools/` | Python helpers: dataset converters and generators, the ILP cross-check, the repository checks and their self-tests |
| `datasets/` | committed dataset trees, `pull.sh` for the shared release, `fetch_upstream.sh` for the MAUE-Miner data |
| `scenarios/` | the scenario registry `scenarios.yaml` and scripts that run or collect scenarios |
| `third_party/` | notices for third-party material, and the probe that calls HAOP-Miner's routine for one test fixture |
| `docs/` | `REFERENCE.md` (generated tables) and `MEASUREMENT.md` (measurement machine and timing rules) |
| `iuno-results/`, `results-invariant/`, `results-probe/` | the three results trees above |
| `run.sh` | builds the code and runs one experiment on one dataset |
| `run_all_experiments.sh` | runs a set of experiments over a set of databases on the measurement machine |
| `run_traversal_baseline.sh`, `run_rna_ablation.sh`, `run_rpl7a_gate.sh`, `run_certified_ranking.sh`, `run_patternjoin_repeats.sh`, `run_span_scaling.sh`, `run_ablation_paired.sh`, `run_process_spread.sh`, `run_process_spread_rest.sh`, `run_ablation_seeded.sh`, `run_followup.sh`, `run_pending_sessions.sh` | measurement sessions: pull, build, run, check and publish |
| `run_iuoo_ablation_all.bat` | Windows helper used for the ablation campaign |
| `push_results.sh` | publishes a finished results directory under `iuno-results/` |
| `MEASUREMENT_RUNBOOK.md` | the next measurement sessions and how to check them |
| `RESULTS_INDEX.tsv`, `UNTRACEABLE_RUNS.tsv` | index of all runs, and the runs without a recorded commit |
| `COMMIT_MAP.tsv` | old to current commit ids for the two history rewrites |
| `LICENSE`, `README.md` | the MIT licence, and this file |
<!-- layout:end -->

Java packages in `core/src/main/java/iuauoosp`: `model`, `io` (file format), `index`
(position dictionary), `occurrence` (enumeration and pattern join), `select` (occurrence
selectors, including the exact window dynamic program), `bound`, `miner` (top-k search),
`measure`, `compare` (Jaccard, Kendall tau-b), `instrument` (timing, memory, run metadata),
`baseline` (adapters for external baselines), `cli` (one entry point per experiment).

## Tests and checks

```
cd core && mvn -q test && cd ..
python3 tools/check_source_english.py          # source is English, no paper numbering
python3 tools/readme_tables.py --check          # generated tables match the source
python3 tools/inventory_results.py              # results trees are consistent
python3 tools/scrub_local_paths.py --self-test
python3 tools/test_inventory_results.py
python3 tools/test_check_artifact_metadata.py
python3 tools/test_history_gate.py
python3 tools/test_analyze_suite.py
python3 tools/test_emit_missing_runs.py
```

Each check exits non-zero on a finding; the Python checks include fault-injection self-tests. `bash tools/install_hooks.sh` installs a pre-commit hook that
runs the source check.

## Licence and third-party material

MIT, see [`LICENSE`](LICENSE).

<https://github.com/wuc567/Pattern-Mining> publishes no licence, so its code and curated data are
not included:

- `baby` (HANP-Miner's `DataSet/baby.txt`): `python3 tools/build_baby.py` downloads the file at a
  pinned commit and rebuilds `datasets/nettree/baby*`, checked against `datasets/nettree/baby.sha256`.
- MAUE-Miner's datasets `SDB2` to `SDB8`: `bash datasets/fetch_upstream.sh`.
- HAOP-Miner's `common.py` is called unmodified by `third_party/haop/rf_probe.py`; see
  [`third_party/haop/NOTICE.md`](third_party/haop/NOTICE.md).
- The Java port of MAUE-Miner used during development is not distributed; see
  [`third_party/maue/NOTICE.md`](third_party/maue/NOTICE.md).

The genome sequences under `datasets/nettree/` (COV, DNA1 to DNA3, SARS2, VIRUS1, VIRUS2 and the
databases built on them) were converted from the sequence files in HANP-Miner's `DataSet` folder
at commit `e39c27e`. They are segments of public reference genomes; COV is the SARS-CoV-2
reference NC_045512.2. Their quantities come from the public depth tracks in `datasets/coverage/`.

The three sequences behind the measured databases of the paper were compared, character by character after
upper-casing, with the reference retrieved from the UCSC REST API (`getData/sequence`) on 2026-12-19, and are
identical (1-based, inclusive coordinates):

| file | reference segment |
|---|---|
| `datasets/nettree/COV.seq` (COV, COV-7h, COV-24h) | wuhCor1 `NC_045512v2:1-29903`, i.e. NC_045512.2 |
| `datasets/nettree/DNA1.seq` (DNA1) | hg38 `chr9:105520547-105526546` |
| `datasets/nettree/RPL7A_geuv.seq` (RPL7A) | hg19 `chr9:136215150-136218149` |

Sources and terms of the depth tracks, as read on 2026-12-19:

- `kimIvtCov` (UCSC wuhCor1): Kim et al., Cell 181(4):914-921, 2020. `mRNA-seq_7hr_1` and `mRNA-seq_24hr_1`
  (UCSC wuhCor1, Weizmann Institute tracks): Finkel et al., Nature 2020, "The coding capacity of SARS-CoV-2".
  UCSC states that its data are freely available for any use, asks users to credit the data contributor, and
  notes that the data are meant for research purposes.
- `gnomad3MeanCoverage` (UCSC hg38): gnomAD v3, Genome Aggregation Database Consortium; released under the
  ODC Open Database License (ODbL). The extract in `datasets/coverage/gnomad3MeanCoverage.chr9.depth` is
  distributed under the same licence, with this attribution.
- RPL7A depth: Geuvadis RNA-seq of 1000 Genomes sample HG00096 (EMBL-EBI, E-GEUV-1), computed with
  `datasets/coverage/fetch_bam_depth.sh`; EMBL-EBI places no restriction beyond those of the data owners.
