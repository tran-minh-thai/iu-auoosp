# Measurement machine runbook

Commands for the machine that produces timings. Everything here reaches that
machine by `git pull`, never by copying files: a synced folder moves a half-edited
draft as readily as a checked one, in no particular order, and leaves nothing
saying which version a run used.

The runbook lives in the repository for the same reason the code does. Sessions
already completed are not repeated here; the run log records them.

## First: resynchronise after a history rewrite (2026-09-25, 2026-11-28)

The history of `main` was rewritten twice, and both times the GitHub repository
was deleted and created again:

- 2026-09-25: commits 62 to 112, to remove an absolute path from 96 artifact files;
- 2026-11-28, before the repository was made public: **every** commit, to replace
  machine home directories with `<home>` in artifacts and logs, and to drop material
  taken from a repository without a licence.

Messages, authors, dates and the final tree were kept; `COMMIT_MAP.tsv` maps every
old hash from either rewrite to the current one. A checkout made before
2026-11-28 still holds the old commits, and every command below this section
starts with `git pull`, so **do this once before anything else**.

**Symptoms.** `git pull` stops with *"Need to specify how to reconcile divergent
branches"*, or with merge conflicts in `results-probe/` and `datasets/`. If it
says *"Repository not found"*, the account this machine uses to reach GitHub has
lost access with the old repository: accept the new collaborator invitation on
GitHub first.

**Never resolve that conflict by hand and never `git push --force`.** Either one
puts the removed commits back on GitHub. `push_results.sh` refuses to publish
such a history (exit code 7), but a push typed by hand goes around it.

The commands are for Git Bash, in the checkout. First make sure nothing
uncommitted is lost -- the reset below discards uncommitted changes to tracked
files (ignored data files such as `datasets/*.seq` are not touched), and the
cleanup at the end empties the stash list, so `git stash list` must print
nothing before you go on:

```bash
cd /c/iu-auoosp
git status
git stash list
git merge --abort 2>/dev/null || true
git rebase --abort 2>/dev/null || true
git fetch --prune origin
```

List the commits that exist only on this machine -- in neither the new history
nor the list of rewritten ones. They are typically results committed by
`push_results.sh` whose push failed:

```bash
git show origin/main:COMMIT_MAP.tsv | awk -F'\t' 'length($1) == 40 { print $1 }' > /tmp/rewritten.txt
git rev-list origin/main > /tmp/new.txt
git rev-list --reverse HEAD | grep -vxFf /tmp/rewritten.txt | grep -vxFf /tmp/new.txt > /tmp/local-only.txt || true
cat /tmp/local-only.txt
```

Move to the new history, then put those commits back on top of it, oldest
first. If the list is empty, the second command does nothing:

```bash
git reset --hard origin/main
if [ -s /tmp/local-only.txt ]; then git cherry-pick $(cat /tmp/local-only.txt); fi
```

Delete the old commits from this machine, and check. The last line must print
`0`; it reads every branch and tag, because an old local branch would keep the
old commits alive even after `main` has moved:

```bash
git reflog expire --expire=now --all
git gc --prune=now --quiet
git rev-list --all | grep -cxFf /tmp/rewritten.txt || true
```

If it prints more than `0`, a branch or tag other than `main` still reaches the
old commits and keeps them alive. This lists every such name:

```bash
git for-each-ref --format='%(refname)' | while read -r ref; do
  if git rev-list "$ref" | grep -qxFf /tmp/rewritten.txt; then echo "$ref"; fi
done
```

For each one: if it holds work of its own, cherry-pick that work onto `main` as
above; then delete it (`git branch -D <name>`, or `git tag -d <name>`) and run
the previous block again.

After the 2026-11-28 rewrite, two more steps, still in Git Bash in the checkout.
The `baby` databases are no longer stored in the repository (their source
publishes no licence), so the reset above removed them; rebuild them from the
authors' file, which the tool downloads and checks byte for byte (it needs the pinned
`numpy` of `tools/requirements.txt`):

```bash
python -m pip install -r tools/requirements.txt
python tools/build_baby.py
```

Commits put back with `cherry-pick` were written by the old code, which recorded
absolute paths. Before publishing them, replace the home directory in the files
they touch; the command prints what it changed, and those changes are committed:

```bash
git diff --name-only origin/main HEAD | tr '\n' '\0' | xargs -0 -r python tools/scrub_local_paths.py --in-place
git commit -am "Replace the home directory in carried-over results" || true
```

After the 2026-09-25 rewrite only: if `git pull` had already succeeded because
this machine pulls with rebase (`pull.rebase=true`), git dropped the old commits
itself, so only the last block was needed. After 2026-11-28 every commit differs,
so a rebase stops on conflicts instead: abort it and follow the steps above. Commit hashes this runbook quotes from before 2026-09-25, such as the one
in the section below, resolve through `COMMIT_MAP.tsv`.

## One command runs all of it

> The checkout on the measurement machine is `C:\iu-auoosp` (`/c/iu-auoosp` in Git Bash),
> spelled like the GitHub repository. The sessions published on 2026-09-25 and 2026-09-26 ran
> from there: their `run_meta.json` files (16 runs) record it. Older artifacts record
> `C:\iu-aunosp`, the checkout used before the history rewrite of 2026-09-25; their paths stay
> as written.
>
> CORRECTION 2026-09-27. This note said the directory was `iu-aunosp`, one letter o, verified on
> the machine on 2026-08-28, and that `/c/iu-auoosp` had never existed. That was true on
> 2026-08-28 and stopped being true when the machine checked out again after the rewrite; the
> commands below said `cd /c/iu-aunosp` until this correction.

```bash
cd /c/iu-auoosp && git pull && bash run_pending_sessions.sh
```

That script does the pull, the build, all five sessions in order, the column
check after the first one, the idle check and the publish. It runs them one after
another rather than at once, logs everything to `run-pending-<timestamp>.log`
beside itself, and stops at the first failure instead of carrying on into hours
of work whose output would be unusable.

The steps below are what it does, written out. Follow them by hand only when a
session has to be repeated on its own.

## Next run: uncertainty of the measured quantities on the three large databases (about 45 hours)

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && bash run_quantity_uncertainty_heavy.sh
```

No timing is recorded: every output is a count or a rank statistic, so start it only when no timed
session is running or queued, and start nothing timed beside it. Three stages, one per database,
each published when it passes its check: ONLINE_RETAIL_II_ALL (~5 h), ONLINE_RETAIL_II_QTY (~15 h),
FIFA (~25 h); times extrapolated from the development machine. The check requires 200 draws in each
of the eight cells, zero scaling violations, and the same unperturbed values in every cell. Pasting it again after an interruption continues from the unfinished run and does not
publish a stage twice. Report back the log the last line names.

## Done (2026-12-15): the ablation with a seed per process on the seven shorter databases (about 4 hours)

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && bash run_ablation_seeded.sh
```

Two stages, each published when it passes its check: the five short databases (~1.5 h), then SIGN
and COV_ivtcov (~2.7 h); times extrapolated. Each process shuffles the order of the arms and the slot
of each pair with its own seed (`--order-seed`). Hypotheses in the header of the script. Pasting it
again continues.

## Done (2026-12-15): the rest of the spread across processes (about 50 hours)

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && bash run_process_spread_rest.sh
```

Four stages, each published as soon as it passes its check: SIGN and COV_ivtcov (ablation and
certified ranking, 5 processes, ~4 h); certified ranking on BMS1, FIFA, ONLINE_RETAIL_II_QTY,
ONLINE_RETAIL_II_ALL (5 processes, ~9 h); ablation without pattern join on those four databases,
one process per stage, three stages (~12 h each). All times extrapolated. Pasting it again after
an interruption continues and does not publish a stage twice. Read all stages together with
`python3 tools/process_spread.py <tree> <tree> ...`.

## Done (2026-12-12): spread across processes on the five short databases

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && bash run_process_spread.sh
```

About 90 minutes (extrapolated). Five fresh JVMs per database (RPL7A_geuv, COV_rna07w, baby,
DNA1_gnomad, COV_rna24w), each running the paired ablation, the five-arm certified ranking and a
two-arm certified ranking (direct and certified-item only). Hypotheses in the header of the script.
Read with `python3 tools/process_spread.py <tree>`. Pasting it again after an interruption
continues; it does not repeat finished runs.

## Done (2026-12-12): ablation paired with its reference, then the certified ranking with the early-stopping probe

One command; each session checks and publishes on its own:

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && bash run_ablation_paired.sh; CERTIFIED_OUT=/c/iuoo-certified-ranking-earlystop bash run_certified_ranking.sh
```

**Ablation, about 1 hour (extrapolated).** `run_ablation_paired.sh`: the fourteen arms on RPL7A_geuv,
COV_rna07w, baby, DNA1_gnomad, COV_rna24w, SIGN and COV_ivtcov, each arm measured interleaved with a
fresh measurement of the reference. Hypothesis in the header of the script.

**Certified ranking, about 130 minutes.** The auto arm's probe now stops as soon as its choice is fixed.
Hypothesis written before this session: certified-auto makes the same choice as before on all eleven
databases, and where it runs the direct path its ratio to direct is within 2% of 1 on every database
(it was 1.044 on baby with the full probe).

## Done (2026-12-11): certified ranking under the interleaved schedule

One command; each session checks and publishes on its own:

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && CERTIFIED_ARM_ORDER=reverse CERTIFIED_DATABASES="baby DNA1_gnomad RPL7A_geuv COV_rna07w COV_rna24w" bash run_certified_ranking.sh; bash run_certified_ranking.sh
```

The arms are now measured interleaved (every round runs each arm once, the order rotates).
The sequential sessions showed the arm measured first 1.7% to 7.7% slower than the same code
measured last. First session, about 10 minutes: five small databases, rotation started from the
reverse end. Second session, about 130 minutes: all eleven databases, forward. Hypothesis written
before these sessions: on the five databases measured in both orders, every ratio to direct agrees
between the two orders within the noise of the arms (about 3%), and certified-auto over direct is
within 3% of 1 wherever it runs the direct path. Output in `/c/iuoo-certified-ranking-5arms-interleaved`
and `/c/iuoo-certified-ranking-5arms-interleaved-reverse`.

## Done (2026-12-11): arm order of the certified ranking, then the miner at span 12 to 24

One command, two sessions, each publishing on its own after its check passes:

```
cd ~/OneDrive/Documents/iu-auoosp && git pull && CERTIFIED_ARM_ORDER=reverse CERTIFIED_DATABASES="baby DNA1_gnomad RPL7A_geuv COV_rna07w COV_rna24w" bash run_certified_ranking.sh; bash run_span_scaling.sh
```

**Arm order (about 10 minutes).** The forward session measured direct first and certified-auto
last. On RPL7A_geuv and COV_rna07w certified-auto ran the direct code path and still came out at
0.931 and 0.905 of direct. Hypothesis written before this session: if the arm measured first is
slowed by a cold JIT, then with the order reversed the same ratio on those two databases is above
1 by a similar amount; if the forward deviation was noise, it is within a few percent of 1 in both
orders. Output in `/c/iuoo-certified-ranking-5arms-reverse`; every row carries `arm_position`.

**Span 12 to 24 (about 8 hours, extrapolated).** `run_span_scaling.sh`: exact selector only, span
12, 16, 20, 24 on the six biological databases and baby, 12 and 16 on FIFA (FIFA at 20 is
extrapolated to about 7.4 hours per call and is not measured). Cell budget 600 minutes. Hypothesis
in the header of the script. Output in `/c/iuoo-span-scaling`.

## Next run: time of the end-to-end ranking with the certificate

One command. It pulls, builds, refuses a dirty tree, measures the five arms of
`certified-ranking` (direct, certified-occurrence, certified-extrema, certified-item,
certified-auto)
on the eleven databases, one after another, smallest first, and publishes and pushes
only if the check passes: one run per database, five rows each, a time in every row,
and the same top-20 values as the direct arm in every row.

```
cd /c/iu-auoosp && git pull && bash run_certified_ranking.sh
```

The work counters of the same scenario are already published
(`results-invariant/certified_ranking_2026-12-09`); this session adds only the time.
The duration is not known: no timing exists yet, and the runner caps every arm of
every database at 60 minutes. A database that already has a run in
`/c/iuoo-certified-ranking-5arms` is skipped, so if the command is interrupted, running
the same line again continues where it stopped. Run it alone, as with every session
here.

## Next run: the pattern-join arm with five repetitions

One command. It pulls, builds, refuses a dirty tree, measures the arm that disables
pattern join on BMS1, FIFA and ONLINE_RETAIL_II_QTY, one after another, shortest first,
each in a run of its own against its own reference, and publishes and pushes only if the
check passes: exactly one row per database, 5 repetitions for the arm and for the
reference, and the arm not cut by its time budget.

```
cd /c/iu-auoosp && git pull && bash run_patternjoin_repeats.sh
```

The published tables have 3 repetitions of this arm on BMS1 and 2 on the other two
databases; every other cell has 5 or more. The estimate is about 25 hours in all (BMS1
about 1.5, FIFA about 8, ONLINE_RETAIL_II_QTY about 15), extrapolated from the single
repetition already published, not measured. The runner's time budget for an arm is raised
to 8000 times the reference mean (default 1000, which would cut the last database short);
the multiplier is written into every row. If the command is interrupted, run the same line
again: a database that already has a run in `/c/iuoo-patternjoin-repeats` is skipped. Run
it alone, as with every session here.

## Next run: the ablation the two genome databases still need

One command. It pulls, builds, refuses a dirty tree, runs fourteen arms per
database in a single run, checks that they really landed in one run against one
reference, and publishes and pushes only if that check passes.

```
cd /c/iu-auoosp && git pull && bash run_rna_ablation.sh
```

## Next run: the gate measurement RPL7A still needs

One command. Same shape as above: it pulls, builds, refuses a dirty tree, runs,
checks that RPL7A came back at every k the other ten databases were measured at,
and publishes and pushes only if that check passes.

```
cd /c/iu-auoosp && git pull && bash run_rpl7a_gate.sh
```

This one has to run there rather than on a laptop: the scenario writes sixteen
wall-clock columns beside the two ranking numbers the manuscript quotes, and a
row is machine-dependent if any of its columns is.

If the check fails the results stay in `/c/iuoo-rna-abl` and nothing is
published, which is the intended outcome: a column stitched from two runs would
make the manuscript's own sentence about that column false.
## Done: the positions axis of SC48

Ran on 2026-09-26 and is published as `iuno-results/20260926-060045` (commit
`9d97b87`, code `a0dca25`). Nothing further to run for SC48.

There is no reason to run that command again, and doing so publishes nothing:
`run.sh` refuses to measure a run it has already done, and `push_results.sh` then
refuses with exit code 8, because the runs left in `/c/iuoo-traversal-positions` are
already published.

## The rule that matters most: one session at a time

Two commands once overlapped for their whole duration. The second run's
`environment.md` recorded 29% CPU load with a `java` process at the top of the
table — which was the first run. Both sets of timings were void.

Run a session, check it, then start the next. Never place two commands at once
and never end one with `&`.

## Why the work splits into sessions at all

Every run measures its own reference, so arm-to-reference ratios inside one
session are always comparable. Three consecutive runs on one database gave
references of 62369.8, 62296.4 and 62295.6 ms — a spread of 0.12%.

Across the whole project the spread reaches 70.8% when runs are far apart or the
machine is busy, which is why the reference check below is not optional.

## Step 0 — update and build, before every session

```bash
cd /c/iu-auoosp && git pull && PATH="/c/iu-auoosp/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean
```

Confirm the pull actually arrived:

```bash
cd /c/iu-auoosp && git log --oneline -1 && ls datasets/nettree/COV_rna24w.seq datasets/nettree/COV_rna07w.seq
```

Both dataset files must be listed. If they are not, stop and report — the pull
did not bring them, and the sessions below cannot run.

## Sessions 5 and 6 — re-measure BMS1

One database was measured with the arms in an order that puts seven of them after
the slowest arm on the table. In that run those seven read 0.60-0.71 and were
marked separable; a run without the slow arm read 0.93-1.07 and fell below the
resolution of the timing protocol. The manuscript currently quotes the first run.

The code now writes `arm_order` and `arm_elapsed_since_run_start_ms` into every
row, so this time the artifact shows for itself which arm ran after which. Last
time that had to be found by comparing two runs from different days by hand.

**Session 5** — 13 arms, no pattern join, roughly 20-40 minutes:

```bash
cd /c/iu-auoosp && IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table" IUOO_DATABASES="BMS1" bash run_all_experiments.sh
```

**Session 6** — pattern join alone, 2 repetitions, roughly 1-1.5 hours:

```bash
cd /c/iu-auoosp && IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" IUOO_DATABASES="BMS1" bash run_all_experiments.sh
```

Write to the new tree `/c/iuoo-bms1`, not into an existing one. The table builder
now refuses to merge two runs with overlapping arm sets inside one tree, so
putting these beside the old runs would discard the run just made.

## Sessions 7 to 9 — the two measured-quantity genome databases

The database the study calls COV is nanopore IVT coverage, which the data
catalogue classes as a degenerate control: the quantity is smoothed nearly flat,
autocorrelation 0.978. These two carry mRNA-seq depth over the same genome and
vary at the scale where two occurrences of a pattern contend for a position,
which is the case the method is about.

**Session 7** — database table and regime, roughly 10-20 minutes:

```bash
cd /c/iu-auoosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS="internal-utility-gate regime-probe support-ranking" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
```

**Session 8** — 13 arms, roughly 1-2 hours:

```bash
cd /c/iu-auoosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
```

**Session 9** — pattern join alone, 2 repetitions, duration unknown:

```bash
cd /c/iu-auoosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
```

The estimates for sessions 8 and 9 are **extrapolated from a twelve-second probe
on a development machine**, not measured. If session 9 passes seven hours, leave
it running and report rather than killing it.

One caution on these two databases: a probe gave 15 counted pairs and 1 skipped
on the larger of them. That denominator is small, so do not draw a strong
conclusion from their conflicting-pair ratio. Raising the pair limit would need
all nine databases re-run at the new limit to stay comparable.

## After every session — check the machine was idle at the start

```bash
cd /c/iu-auoosp && grep -A8 "Load at the start" /c/iuoo-bms1/suite_*/environment.md /c/iuoo-rna/suite_*/environment.md 2>/dev/null | grep -iE "cpu load|java"
```

CPU load must be low and no `java` line may appear. A `java` line means a previous
session is still running; wait for it and run this session again.

## After session 5 — check the new columns were written

```bash
cd /c/iu-auoosp && python -c "
import csv,glob,os
for d in sorted(glob.glob('/c/iuoo-bms1/ablation_*')):
    rows=list(csv.DictReader(open(os.path.join(d,'raw_results.csv'),encoding='utf-8-sig')))
    if not rows: continue
    order=[int(r['arm_order']) for r in rows]
    print(os.path.basename(d), 'arm_order =', order, '| is 1..n:', order==list(range(1,len(order)+1)))
    print('  elapsed marks:', [r['arm_elapsed_since_run_start_ms'] for r in rows])
"
```

`arm_order` must run 1..n with no gap and no repeat. A `KeyError` means the
machine is running an older build — go back to step 0.

## Publishing the results — once, after everything is done

```bash
cd /c/iu-auoosp && bash push_results.sh /c/iuoo-bms1 && bash push_results.sh /c/iuoo-rna
```

## What to report back

The CPU load and `java` lines from the idle check; the output of the column check;
how many arms were recorded in each session; how long each session took; and the
final `Published ...` line.
