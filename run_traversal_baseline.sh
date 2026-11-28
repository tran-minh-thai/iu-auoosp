#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Time and peak memory of the queue-traversal baseline against the exact selector,
# on the eleven databases of the ablation tables, along k, the span upper bound and
# database size.
#
#   bash run_traversal_baseline.sh
#   TRAVERSAL_AXES=positions TRAVERSAL_DATABASES="DNA1_gnomad RPL7A_geuv COV_rna07w COV_rna24w COV_ivtcov" \
#       bash run_traversal_baseline.sh
#
# The second form measures only the positions axis (every sequence cut to its first
# 20..100% of positions) on the five one-sequence databases, where the size axis
# cannot act. Each choice of axes writes into its own directory, so a later session
# never republishes the runs of an earlier one.
#
# WHAT RUNS. Scenario SC48, runner RunTraversalBaseline, once per database. Each
# run measures eleven points (k in 10/20/50/100, span upper bound in 4/6/8/10,
# database prefixes of 20..100%, one axis at a time around k=20, span 8, all
# sequences) for two arms of the same miner: the exact selector and the queue
# traversal of HAOP-Miner's support routine extended with gap and span admission.
# Every arm and point gets the timing protocol (3 warm-ups, 5 repetitions) and one
# further call for the peak-heap interval.
#
# ORDER. Smallest databases first, so a problem with writing the artifacts shows
# in minutes rather than after the long ones.
#
# The run writes into its own directory and is published from there only after
# the check below passes, so a failure leaves nothing half-merged into the results.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
AXES="${TRAVERSAL_AXES:-}"
if [ -z "${AXES}" ]; then
  OUT=/c/iuoo-traversal
else
  OUT="/c/iuoo-traversal-$(printf '%s' "${AXES}" | tr ',' '-')"
fi
# Windows Python needs C:/..., not the /c/... that Git Bash hands the shell; see
# run_rna_ablation.sh for the case where a check found nothing because of this.
OUT_NATIVE="$(cygpath -m "${OUT}" 2>/dev/null || echo "${OUT}")"

if command -v python3 >/dev/null 2>&1; then
  PY=python3
elif command -v python >/dev/null 2>&1 && python -c 'import sys; sys.exit(0 if sys.version_info[0] >= 3 else 1)' 2>/dev/null; then
  PY=python
else
  echo "STOPPED: no python3 and no python 3 on PATH, so the check cannot run." >&2
  echo "         Without it nothing verifies the run, and nothing is published." >&2
  exit 6
fi
LOG="${ROOT}/run-traversal-baseline-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${TRAVERSAL_DATABASES:-baby DNA1_gnomad RPL7A_geuv COV_rna07w COV_rna24w COV_ivtcov BMS1 SIGN ONLINE_RETAIL_II_QTY ONLINE_RETAIL_II_ALL FIFA}"
ARMS=2

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
die () {
  printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"
  if [ -s "${LOG}" ]; then
    printf '\n--- last 25 lines of %s ---\n' "${LOG}"
    tail -n 25 "${LOG}" | sed 's/^/  /'
  fi
  exit 1
}

{ echo "run_traversal_baseline.sh"
  echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"
  echo "out     : ${OUT}"
  echo "axes    : ${AXES:-runner default (k,span-max,size)}"
  echo "dbs     : ${DATABASES}"; } > "${LOG}"

say "UPDATE AND BUILD"
git pull >>"${LOG}" 2>&1 || die "git pull failed. Nothing ran."
if ! PATH="${ROOT}/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean >>"${LOG}" 2>&1; then
  echo "  the build step printed this:" | tee -a "${LOG}"
  tail -n 30 "${LOG}" | sed 's/^/    /'
  die "build failed. The lines above are the tail of ${LOG}.
  A refusal from the source gate is not a compiler error: run  bash run.sh build clean
  on its own to see it."
fi
echo "  commit: $(git rev-parse --short HEAD)" | tee -a "${LOG}"
dirty="$(git status --porcelain --untracked-files=no)"
if [ -n "${dirty}" ]; then
  { echo "  the following tracked files differ from the commit:"
    echo "${dirty}" | sed 's/^/    /'; } 2>&1 | tee -a "${LOG}"
  die "the working tree has uncommitted changes, so the commit stamped on these
  numbers would not describe the code that produced them.
  Whitespace or line endings only:  git config core.autocrlf input   then   git checkout -- .
  A mode change only:               git config core.fileMode false
  Real content changes: commit or stash them before measuring."
fi

say "MEASURE -- axes ${AXES:-k,span-max,size}, ${ARMS} arms per database  ($(date '+%H:%M:%S'))"
echo "  Estimated duration: see MEASUREMENT_RUNBOOK.md. It is EXTRAPOLATED from a" | tee -a "${LOG}"
echo "  counters-only probe on the development machine, not measured here." | tee -a "${LOG}"
started=${SECONDS}
# As in run_rna_ablation.sh, the exit code of this step decides nothing: the suite
# refuses a run it has already done and exits non-zero to say so. The check below
# reads the tree and decides.
env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
    IUOO_EXPERIMENTS=traversal-baseline IUOO_DATABASES="${DATABASES}" \
    IUOO_TRAVERSAL_AXES="${AXES}" IUOO_SKIP_EXTERNAL_BASELINE=1 \
    bash run_all_experiments.sh >>"${LOG}" 2>&1
suite_code=$?
if [ "${suite_code}" -ne 0 ]; then
  echo "  the measuring step exited ${suite_code}; the check below says what landed." | tee -a "${LOG}"
fi
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- one run per database, every point x ${ARMS} arms, times and memory present"
"${PY}" -c "
import csv, glob, json, os, sys

want = '''${DATABASES}'''.split()
arms = ${ARMS}
want_axes = '''${AXES:-k,span-max,size}'''
files = sorted(glob.glob(os.path.join('''${OUT_NATIVE}''', 'traversal-baseline_*', 'raw_results.csv')))
if not files:
    print('no traversal-baseline run under ${OUT_NATIVE}. The suite log says why:')
    for name in ('runs.tsv', 'output.log'):
        for path in sorted(glob.glob(os.path.join('''${OUT_NATIVE}''', 'suite_*', name))):
            print('--- ' + path)
            for line in open(path, encoding='utf-8', errors='replace').read().strip().splitlines()[-25:]:
                print('    ' + line)
    raise SystemExit('nothing to check, and the log above says why')

by_db = {}
for path in files:
    rows = list(csv.DictReader(open(path, encoding='utf-8-sig')))
    if rows:
        by_db.setdefault(rows[0]['dataset'], []).append((path, rows))

bad = 0
for name in want:
    runs = by_db.get(name, [])
    if len(runs) != 1:
        print(f'{name:22s} FAIL  {len(runs)} runs (want exactly 1)')
        bad += 1
        continue
    path, rows = runs[0]
    # The number of points and the axes come from the run's own metadata, not from
    # a constant here: a constant is right for one choice of axes and silently
    # wrong for every other.
    meta = json.load(open(os.path.join(os.path.dirname(path), 'run_meta.json'), encoding='utf-8-sig'))
    points = int(meta['points'])
    axes_ok = meta.get('axes') == want_axes
    statuses = {}
    for r in rows:
        statuses[r['status']] = statuses.get(r['status'], 0) + 1
    timed = sum(1 for r in rows if r.get('time_mean_ms', '') != '')
    memory = [r for r in rows if r.get('memory_peak_heap_upper_bytes', '') != '']
    bracket_broken = sum(1 for r in memory if r.get('memory_bracket_holds') != 'true')
    ok = (axes_ok and len(rows) == points * arms and 'time_mean_ms' in rows[0]
          and timed == len(rows) - statuses.get('out_of_memory', 0)
          and bracket_broken == 0)
    detail = ', '.join(f'{k}={v}' for k, v in sorted(statuses.items()))
    print(f'{name:22s} {\"ok  \" if ok else \"FAIL\"}  rows={len(rows)}/{points * arms}  '
          f'timed={timed}  with_memory={len(memory)}  bracket_broken={bracket_broken}  [{detail}]')
    if not axes_ok:
        print(f'{\"\":22s}       axes in run_meta.json are {meta.get(\"axes\")!r}, this session asked for {want_axes!r}')
    if 'time_mean_ms' not in rows[0]:
        print(f'{\"\":22s}       NO time column: the run did not see a measurement machine '
              f'(timing_and_memory_reason in run_meta.json says why)')
    bad += 0 if ok else 1
print()
print(f'{len(want) - bad} of {len(want)} databases complete. Cells that ran over budget or out')
print('of memory are recorded with that status, not dropped, and count as complete here.')
sys.exit(1 if bad else 0)
" 2>&1 | tee -a "${LOG}"
if [ "${PIPESTATUS[0]}" -ne 0 ]; then
  die "the run does not meet the condition it was made for, so it is NOT published.
  The tree is left at ${OUT} to look at. Report the check output above."
fi

say "PUBLISH AND PUSH"
bash push_results.sh "${OUT}" >>"${LOG}" 2>&1 || die "publishing failed. See ${LOG}"
git fetch -q origin >>"${LOG}" 2>&1 || die "results committed but could not reach the remote to confirm."
local_head="$(git rev-parse HEAD)"
remote_head="$(git rev-parse origin/main 2>/dev/null || echo none)"
echo "  commit : $(git log --oneline -1)" | tee -a "${LOG}"
if [ "${local_head}" != "${remote_head}" ]; then
  die "the results are committed but NOT on the remote.
  local  ${local_head}
  origin ${remote_head}
  Run: git push origin HEAD"
fi
echo "  pushed : origin/main is at $(git rev-parse --short HEAD)" | tee -a "${LOG}"

say "DONE  ($(date '+%H:%M:%S'), $(( SECONDS / 60 )) min total)"
echo "Report back the check table above and this log:" | tee -a "${LOG}"
echo "  ${LOG}" | tee -a "${LOG}"
