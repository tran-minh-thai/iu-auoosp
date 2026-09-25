# Measurement machine runbook

Commands for the machine that produces timings. Everything here reaches that
machine by `git pull`, never by copying files: a synced folder moves a half-edited
draft as readily as a checked one, in no particular order, and leaves nothing
saying which version a run used.

The runbook lives in the repository for the same reason the code does. Sessions
already completed are not repeated here; the run log records them.

## First: resynchronise after the history rewrite (2026-09-25)

On 2026-09-25 commits 62 to 112 of `main` were rewritten to remove an absolute
path from 96 artifact files, and the GitHub repository was deleted and created
again. Nothing else in those commits changed; `COMMIT_MAP.tsv` pairs each old
hash with its new one. A checkout made before that date still holds the old
commits, and every command below this section starts with `git pull`, so
**do this once before anything else**.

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
cd /c/iu-aunosp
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

If `git pull` had already succeeded because this machine pulls with rebase
(`pull.rebase=true`), git dropped the old commits itself: run only the last
block. Commit hashes this runbook quotes from before 2026-09-25, such as the one
in the section below, resolve through `COMMIT_MAP.tsv`.

## One command runs all of it

```bash
> The directory is `iu-aunosp`, one letter o, while the GitHub repository is
> `iu-auoosp` with two. That is not a typo to fix: the checkout on the
> measurement machine predates the rename of the algorithm from AUNOSP to
> AUOOSP and was never renamed, and every artifact it has written records the
> old spelling. Renaming it now would make the paths in 198 artifacts point at
> a directory that no longer exists, for no gain. Verified on the machine
> 2026-08-28: `/c/iu-aunosp`, repository at commit d1a893c.
>
> An earlier version of this file said `/c/iu-auoosp` in eleven places, so every
> command here failed at the first `cd`.

cd /c/iu-aunosp && git pull && bash run_pending_sessions.sh

## Next run: the ablation the two genome databases still need

One command. It pulls, builds, refuses a dirty tree, runs fourteen arms per
database in a single run, checks that they really landed in one run against one
reference, and publishes and pushes only if that check passes.

```
cd /c/iu-aunosp && git pull && bash run_rna_ablation.sh
```

## Next run: the gate measurement RPL7A still needs

One command. Same shape as above: it pulls, builds, refuses a dirty tree, runs,
checks that RPL7A came back at every k the other ten databases were measured at,
and publishes and pushes only if that check passes.

```
cd /c/iu-aunosp && git pull && bash run_rpl7a_gate.sh
```

This one has to run there rather than on a laptop: the scenario writes sixteen
wall-clock columns beside the two ranking numbers the manuscript quotes, and a
row is machine-dependent if any of its columns is.

If the check fails the results stay in `/c/iuoo-rna-abl` and nothing is
published, which is the intended outcome: a column stitched from two runs would
make the manuscript's own sentence about that column false.
```

That script does the pull, the build, all five sessions in order, the column
check after the first one, the idle check and the publish. It runs them one after
another rather than at once, logs everything to `run-pending-<timestamp>.log`
beside itself, and stops at the first failure instead of carrying on into hours
of work whose output would be unusable.

The steps below are what it does, written out. Follow them by hand only when a
session has to be repeated on its own.

## Next run: the queue-traversal baseline, time and memory (SC48)

One command, same shape as the two above: it pulls, builds, refuses a dirty tree,
measures, checks, and publishes and pushes only if the check passes.

```
cd /c/iu-aunosp && git pull && bash run_traversal_baseline.sh
```

What it measures: on the eleven databases of the ablation tables, the exact
selector and the queue traversal of HAOP-Miner's support routine (extended with
gap and span admission), both inside this miner, at eleven points — k of
10/20/50/100, span upper bound of 4/6/8/10, and the first 20/40/60/80/100% of the
sequences — with three warm-ups, five repetitions and one peak-memory call per arm
and point. Smallest databases run first, so a problem with the artifacts shows in
the first minutes.

How long: between about 2 and 7 hours. That is EXTRAPOLATED, not measured. The
lower figure is a counters-only run of the same design on the development machine
times the nine calls per cell; the upper one is this machine's own reference times
from the ablation runs times the 198 calls per database. FIFA and Retail-Q take
most of it. Neither figure knows how fast the traversal arm is on this machine.

It is independent of the two runs above and may go before or after them, but the
rule below still holds: one session at a time.

The check refuses to publish unless every database has exactly one run of 22 rows
with time columns, and every memory interval it recorded is a true interval. A
cell that ran over its budget or out of memory is written with that status and
does not block publication.

Report back: the check table, the log path it prints, the total duration, and the
idle-check lines for `/c/iuoo-traversal`.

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
cd /c/iu-aunosp && git pull && PATH="/c/iu-aunosp/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean
```

Confirm the pull actually arrived:

```bash
cd /c/iu-aunosp && git log --oneline -1 && ls datasets/nettree/COV_rna24w.seq datasets/nettree/COV_rna07w.seq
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
cd /c/iu-aunosp && IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table" IUOO_DATABASES="BMS1" bash run_all_experiments.sh
```

**Session 6** — pattern join alone, 2 repetitions, roughly 1-1.5 hours:

```bash
cd /c/iu-aunosp && IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" IUOO_DATABASES="BMS1" bash run_all_experiments.sh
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
cd /c/iu-aunosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS="internal-utility-gate regime-probe support-ranking" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
```

**Session 8** — 13 arms, roughly 1-2 hours:

```bash
cd /c/iu-aunosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
```

**Session 9** — pattern join alone, 2 repetitions, duration unknown:

```bash
cd /c/iu-aunosp && IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh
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
cd /c/iu-aunosp && grep -A8 "Load at the start" /c/iuoo-bms1/suite_*/environment.md /c/iuoo-rna/suite_*/environment.md 2>/dev/null | grep -iE "cpu load|java"
```

CPU load must be low and no `java` line may appear. A `java` line means a previous
session is still running; wait for it and run this session again.

## After session 5 — check the new columns were written

```bash
cd /c/iu-aunosp && python -c "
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
cd /c/iu-aunosp && bash push_results.sh /c/iuoo-bms1 && bash push_results.sh /c/iuoo-rna
```

## What to report back

The CPU load and `java` lines from the idle check; the output of the column check;
how many arms were recorded in each session; how long each session took; and the
final `Published ...` line.
