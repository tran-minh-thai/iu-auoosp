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

## What is here

| directory | contents |
|---|---|
| `core/` | the miner: model, occurrence enumeration, selectors, upper bounds, top-k search, and the experiment runners |
| `tools/` | Python helpers for building datasets and for the independent ILP cross-check |
| `datasets/` | empty; `pull.sh` fetches the shared data, `fetch_upstream.sh` the baseline authors' own |
| `third_party/` | notice and terms for the baseline port |

## Requirements

- JDK 17 or newer, and Maven
- Python 3.10 or newer, only for the helpers in `tools/`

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
bash datasets/pull.sh                       # nine databases from the shared release
bash datasets/fetch_upstream.sh             # the baseline authors' own, from their repository
```

`pull.sh` downloads a release of
<https://github.com/tran-minh-thai/huspm-datasets>, verifies it against the
manifest published with that same release, and converts it to the two-file format
this loader reads. Pass a tag to pin a version:
`bash datasets/pull.sh v1.1.1-seed42-lognormal`.

Two of the nine carry itemsets holding several items, and the data supplies no
order inside an itemset. The converter applies one and says so, and results on
those two are comparable only to results that state the same rule. See
[`datasets/README.md`](datasets/README.md).

## Run an experiment

```
bash run.sh                       # list experiments and available datasets
bash run.sh internal-utility-gate ONLINE_RETAIL_II_QTY
bash run.sh ranking-invariance SIGN --k 40
```

Each run writes `<tree>/<run_id>/` containing `raw_results.csv` and a
`run_meta.json` that records the command line, the JVM, the machine, and SHA-256
hashes of both the input data and the compiled classes. The hashes are what let you
tell "this number is stale" apart from "the code has changed since".

Which tree depends on who is running. The measurement machine names its own with
`IUOO_RESULTS_DIR`, and its timings are collected under `iuno-results/`. A run
that names no tree writes to `results-probe/`, and the script says so on the way
past: a destination nobody chose is a probe, not a measurement. Counts that do
not depend on the machine live in `results-invariant/`.

Each tree declares its role in its own `.artifact-tree` marker, and the tools
read that line rather than inferring anything from the directory name. A tree
with no declared role is refused, because guessing is how a probe number reaches
a timing table.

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

Both checkers have fault-injection suites next to them, `tools/test_*.py`.
Breaking either checker turns its suite red; that is the only evidence they
check anything.

Repeating a run that has already been done -- same experiment, same flags, same
data, same code -- is refused with exit code 6, because it only produces a second
number for a question already answered. Set `IUOO_FORCE=1` when the repetition is
the point, as in a stability check.

Common flags, accepted by most experiments:

| flag | meaning |
|---|---|
| `--k` | how many patterns to keep |
| `--k-values` | comma-separated list of k, one output row per value |
| `--gap-min`, `--gap-max` | allowed gap between consecutive positions |
| `--span-min`, `--span-max` | allowed span of one occurrence |
| `--max-pattern-length` | longest pattern to enumerate |
| `--repetitions` | timed repetitions |
| `--out` | results directory |

Defaults differ per experiment — `k` is 20, 40 or 50 and `max-pattern-length` is 3,
4 or 10 depending on the runner — so pass the values you want explicitly rather than
relying on them. Whatever is used is recorded in `run_meta.json`, which is the copy
to trust when reading a result later.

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
a comment or a printed line must not carry a section, equation or theorem number
from the paper: that numbering is a separate number space and a reference into it
dies silently when the paper is renumbered. The check exits non-zero on either,
and prints how many files it scanned so that a clean report cannot be confused
with a report over nothing. The self-test injects one fault of each kind and
fails unless every one is caught.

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

Comparison against MAUE-Miner needs its data and its shipped configuration:

```
bash datasets/fetch_upstream.sh
bash run.sh external-baseline SDB6 \
  --maue-sequences datasets/upstream/maue/SDB6.txt \
  --maue-utilities datasets/upstream/maue/SDB6_NoExt.txt \
  --min-eau 1500 --max-time-seconds 10800 --repetitions 5
```

Read [`third_party/maue/PORT_NOTICE.md`](third_party/maue/PORT_NOTICE.md) before
using that comparison for anything: the port exists only to make a timing comparison
possible, and it must not be used for claims about what the original computes.

## The whole suite at once

```
IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_DEDICATED_MACHINE=1 \
    bash run_all_experiments.sh
```

Runs every timing experiment across the five databases named in the script, writes
the machine, JVM, memory settings and load into `environment.md` next to the
results, and logs the exit code of every run. `IUOO_DATABASES` and
`IUOO_EXPERIMENTS` narrow it to a subset for a dry run first; the nine databases
`pull.sh` fetches are all valid values.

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
| `select` | occurrence selectors, including the exact window dynamic program |
| `bound` | upper bounds used for pruning |
| `miner` | top-k search and its configuration |
| `measure` | the average-utility measure |
| `compare` | ranking comparison (Jaccard, Kendall tau-b) |
| `instrument` | timing protocol, counters, run metadata, result writer |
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
