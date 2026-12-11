#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Time and peak memory of the full miner (exact window selector only) at span upper
# bounds 12 to 24 on the dense databases, where the number of tracked positions b of a
# window reaches the span and the 2^b states of the window program start to dominate.
#
#   bash run_span_scaling.sh
#
# WHAT RUNS. Scenario traversal-baseline, runner RunTraversalBaseline, with
# --arms exact-window-dp --axes span-max: one run per database, one row per span value,
# k = 20, gap [0,2], pattern length 4, every point under the timing protocol (3 warm-ups,
# tiered repetitions) and one further call for the peak-heap interval.
#
# SPANS. 12, 16, 20 and 24 on the six biological databases and baby; 12 and 16 on FIFA.
# FIFA at span 20 is extrapolated to about 7.4 hours per call (counted states at span 20
# over states at span 10, times the time measured at span 10); with nine calls per point
# that is days, so it is left out and named as not measured.
#
# BUDGET. The runner abandons a point once its calls have used --cell-budget-minutes of
# wall time, checked after the first warm-up. The default 60 would abandon FIFA at span 16
# (about 37 minutes per call, extrapolated) after two warm-ups and record no time. 600
# lets it finish; a point that still exceeds it is written with that status, not dropped.
#
# PRE-REGISTERED HYPOTHESIS (written before this session ran). On these databases, from
# span 12 up, the time of a point is proportional to the number of window states the
# selector allocates (results-invariant/window_states_2026-12-08/summary.md), and the
# peak heap stays within the base of the miner plus about 2 x 12 x 2^b_max bytes.
#
# ORDER. Shortest first. A database that already has a run in the output tree is skipped,
# so running the command again after an interruption continues instead of repeating.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT="${SPAN_OUT:-/c/iuoo-span-scaling}"
# The same directory in a form Windows Python understands. Git Bash hands the
# shell an MSYS path like /c/iuoo-rna-abl, and the Python on that machine is a
# native Windows build that resolves it to nothing -- so a check written with
# the shell path found no runs and reported none, while the runs sat there and
# Java had written them under C:\\iuoo-rna-abl. cygpath -m gives C:/iuoo-rna-abl,
# which both understand; elsewhere there is no cygpath and the path is already
# right.
OUT_NATIVE="$(cygpath -m "${OUT}" 2>/dev/null || echo "${OUT}")"

# python3 first, then python. Git Bash on the measurement machine has
# "python" and often no "python3" at all, while a development machine is
# usually the other way round. tools/source_gate.sh already learned this the
# hard way; the same rule belongs here, and the fallback is version-checked
# rather than trusted by name.
if command -v python3 >/dev/null 2>&1; then
  PY=python3
elif command -v python >/dev/null 2>&1 && python -c 'import sys; sys.exit(0 if sys.version_info[0] >= 3 else 1)' 2>/dev/null; then
  PY=python
else
  echo "STOPPED: no python3 and no python 3 on PATH, so the check cannot run." >&2
  echo "         Without it nothing verifies the run, and nothing is published." >&2
  exit 6
fi
LOG="${ROOT}/run-span-scaling-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${SPAN_DATABASES:-RPL7A_geuv COV_rna07w DNA1_gnomad baby COV_rna24w COV_ivtcov FIFA}"
spans_for () {
  case "$1" in
    FIFA) echo "12,16" ;;
    *)    echo "12,16,20,24" ;;
  esac
}

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
# Every stop prints the tail of the log, not a pointer to it. Four separate
# refusals in this script sent the reader to the log to find out why, and each
# was fixed on its own; this fixes the shape instead of the instance.
die () {
  printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"
  if [ -s "${LOG}" ]; then
    printf '\n--- last 25 lines of %s ---\n' "${LOG}"
    tail -n 25 "${LOG}" | sed 's/^/  /'
  fi
  exit 1
}

{ echo "run_span_scaling.sh"
  echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"
  echo "out     : ${OUT}"; } > "${LOG}"

say "UPDATE AND BUILD"
git pull >>"${LOG}" 2>&1 || die "git pull failed. Nothing ran."
# On failure the reason goes to the screen, not only to the log. Sending a
# reader to a log to find out why a gate refused is the same mistake this script
# already made once with the dirty-tree check.
if ! PATH="${ROOT}/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean >>"${LOG}" 2>&1; then
  echo "  the build step printed this:" | tee -a "${LOG}"
  tail -n 30 "${LOG}" | sed 's/^/    /'
  die "build failed. The lines above are the tail of ${LOG}.
  A refusal from the source gate is not a compiler error: it means a source file
  is not English or carries paper numbering. Run this to see it on its own:
    bash run.sh build clean"
fi
echo "  commit: $(git rev-parse --short HEAD)" | tee -a "${LOG}"
# A dirty tree makes the commit recorded beside every number describe code that
# did not run, which is worse than recording nothing: nobody thinks to ask.
#
# The refusal names the files and says what kind of difference each one has. A
# guard that only says "something is dirty" sends the reader to the log to find
# out what, and the first version of this one did exactly that.
dirty="$(git status --porcelain --untracked-files=no)"
if [ -n "${dirty}" ]; then
  { echo "  the following tracked files differ from the commit:"
    echo "${dirty}" | sed 's/^/    /'
    echo
    echo "  what kind of difference each one has:"
    git diff --name-only | while read -r f; do
      [ -n "${f}" ] || continue
      if [ -z "$(git diff --ignore-all-space -- "${f}")" ]; then
        kind="whitespace or line endings only"
      else
        kind="$(git diff --numstat -- "${f}" | awk '{print $1" added, "$2" removed"}')"
      fi
      mode_old="$(git ls-files -s -- "${f}" | awk '{print $1}')"
      printf '    %-40s %s (mode in index %s)\n' "${f}" "${kind}" "${mode_old}"
    done; } 2>&1 | tee -a "${LOG}"
  die "the working tree has uncommitted changes, so the commit stamped on these
  numbers would not describe the code that produced them.

  If the differences above are whitespace or line endings only, the fix is once
  and for all:   git config core.autocrlf input   then   git checkout -- .
  If a mode changed and nothing else:               git config core.fileMode false
  If the content really changed, commit or stash it before measuring."
fi

say "DATA -- every database must be present before anything is measured"
missing=""
for db in ${DATABASES}; do
  found=""
  for c in "datasets/${db}.seq" datasets/*/"${db}.seq"; do
    [ -f "${c}" ] && { found=1; break; }
  done
  [ -n "${found}" ] || missing="${missing} ${db}"
done
if [ -n "${missing}" ]; then
  die "no data file for:${missing}
  Nothing was measured. In this checkout run, once:
    bash datasets/pull.sh
    python -m pip install -r tools/requirements.txt
    python tools/build_baby.py
  then run this command again."
fi
echo "  all databases present" | tee -a "${LOG}"

say "MEASURE -- exact selector, span 12 to 24  ($(date '+%H:%M:%S'))"
echo "  Estimated duration: about 8 hours, most of it FIFA at span 16 (about 37 min per call," | tee -a "${LOG}"
echo "  nine calls). EXTRAPOLATED from states counted on the development machine and the" | tee -a "${LOG}"
echo "  time measured at span 10; not measured." | tee -a "${LOG}"
started=${SECONDS}
for db in ${DATABASES}; do
  if grep -qs "\"dataset\": \"${db}\"" "${OUT}"/traversal-baseline_*/run_meta.json 2>/dev/null; then
    echo "  ${db}: already in ${OUT}, skipped" | tee -a "${LOG}"
    continue
  fi
  printf '  %s  %s  spans %s\n' "$(date '+%H:%M:%S')" "${db}" "$(spans_for "${db}")" | tee -a "${LOG}"
  env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
      bash run.sh traversal-baseline "${db}" --arms exact-window-dp --axes span-max \
          --span-max-values "$(spans_for "${db}")" --cell-budget-minutes 600 >>"${LOG}" 2>&1
  code=$?
  [ "${code}" -eq 0 ] || echo "  ${db}: exited ${code}; the check below says what landed." | tee -a "${LOG}"
done
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- one run per database, one row per span, a time and a heap interval in every finished row"
"${PY}" -c "
import csv, glob, json, os, sys

want = '${DATABASES}'.split()
spans = {d: ('12,16' if d == 'FIFA' else '12,16,20,24').split(',') for d in want}
files = sorted(glob.glob(os.path.join('${OUT_NATIVE}', 'traversal-baseline_*', 'raw_results.csv')))
if not files:
    raise SystemExit('no traversal-baseline run under ${OUT_NATIVE}; the log says why')
by_db = {}
for path in files:
    rows = list(csv.DictReader(open(path, encoding='utf-8-sig')))
    meta = json.load(open(os.path.join(os.path.dirname(path), 'run_meta.json'), encoding='utf-8'))
    if rows:
        by_db.setdefault(rows[0]['dataset'], []).append((rows, meta))
bad = 0
for name in want:
    runs = by_db.get(name, [])
    if len(runs) != 1:
        print(f'{name:14s} FAIL  {len(runs)} runs (want exactly 1)')
        bad += 1
        continue
    rows, meta = runs[0]
    got = [r['span_max'] for r in rows]
    arms = {r['arm'] for r in rows}
    finished = [r for r in rows if r['status'] == 'ok']
    timed = [r for r in finished if r.get('time_mean_ms') and r.get('memory_peak_heap_upper_bytes')]
    ok = (sorted(got, key=int) == sorted(spans[name], key=int) and arms == {'exact-window-dp'}
          and len(timed) == len(finished) and meta.get('timing_and_memory_recorded') is True)
    status = ' '.join(f\"{r['span_max']}:{r['status']}\" for r in rows)
    print(f'{name:14s} {\"ok  \" if ok else \"FAIL\"}  rows={len(rows)}/{len(spans[name])}  finished={len(finished)}  timed={len(timed)}  {status}')
    bad += 0 if ok else 1
print()
print(f'{len(want) - bad} of {len(want)} databases complete. A status other than ok is a result, not a failure.')
sys.exit(1 if bad else 0)
" 2>&1 | tee -a "${LOG}"
if [ "${PIPESTATUS[0]}" -ne 0 ]; then
  die "the run does not meet the condition it was made for, so it is NOT published.
  The tree is left at ${OUT} to look at. Report the check output above."
fi

say "PUBLISH AND PUSH"
# push_results.sh commits the tree and runs git push itself. It is checked here
# rather than trusted: a push that failed on the network leaves the results
# sitting in a local commit nobody else can see, and the run would look finished.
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
