#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Time of the end-to-end weighted top-k ranking with and without the rank-invariance
# certificate, on the eleven databases of the threshold-miss runs.
#
#   bash run_certified_ranking.sh
#
# WHAT RUNS. Scenario certified-ranking, runner RunCertifiedRanking, once per database:
# five arms (direct, certified-occurrence, certified-extrema, certified-item, certified-auto) that must
# return the same top-20 weighted values, each under the timing protocol. The work
# counters are already published under results-invariant/certified_ranking_2026-12-09;
# this session adds only what a counter cannot give, the time.
#
# ORDER. Smallest databases first, so a problem with writing the artifacts shows in
# minutes. A database that already has a run in the output tree is skipped, so running
# the command again after an interruption continues instead of repeating.
#
# The run writes into its own directory and is published from there only after the
# check below passes, so a failure leaves nothing half-merged into the results.
set -u


ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
# SCHEDULE. The arms are measured interleaved: every round runs each arm once and the
# order rotates from round to round (TimingProtocol.measureInterleaved). Measured one
# after another, the arm measured first came out 1.7% to 7.7% slower than the same code
# measured last (iuno-results/20261211-084034-92fe36b against 20261211-112950-d4cc103).
# CERTIFIED_SCHEDULE=sequential restores that earlier protocol, only to reproduce it.
#
# CERTIFIED_ARM_ORDER=reverse starts the rotation from the opposite end. Under the
# interleaved schedule both orders must give the same ratios within noise; running both
# on a few databases is the check that the schedule removed the position effect.
# Each order and schedule writes into its own directory, so sessions are never merged.
ARM_ORDER="${CERTIFIED_ARM_ORDER:-forward}"
SCHEDULE="${CERTIFIED_SCHEDULE:-interleaved}"
case "${SCHEDULE}" in
  interleaved) SCHED_FLAG=""; SCHED_META="interleaved-rotating"; SUFFIX="-interleaved" ;;
  sequential)  SCHED_FLAG="--sequential"; SCHED_META="sequential"; SUFFIX="" ;;
  *) echo "STOPPED: CERTIFIED_SCHEDULE must be interleaved or sequential, got ${SCHEDULE}" >&2; exit 2 ;;
esac
case "${ARM_ORDER}" in
  forward) OUT="${CERTIFIED_OUT:-/c/iuoo-certified-ranking-5arms${SUFFIX}}" ;;
  reverse) OUT="${CERTIFIED_OUT:-/c/iuoo-certified-ranking-5arms${SUFFIX}-reverse}" ;;
  *) echo "STOPPED: CERTIFIED_ARM_ORDER must be forward or reverse, got ${ARM_ORDER}" >&2; exit 2 ;;
esac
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
LOG="${ROOT}/run-certified-ranking-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${CERTIFIED_DATABASES:-baby DNA1_gnomad RPL7A_geuv COV_rna07w COV_rna24w COV_ivtcov BMS1 SIGN ONLINE_RETAIL_II_QTY ONLINE_RETAIL_II_ALL FIFA}"
ARMS=5

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
die () {
  printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"
  if [ -s "${LOG}" ]; then
    printf '\n--- last 25 lines of %s ---\n' "${LOG}"
    tail -n 25 "${LOG}" | sed 's/^/  /'
  fi
  exit 1
}

{ echo "run_certified_ranking.sh"
  echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"
  echo "out     : ${OUT}"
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

say "MEASURE -- ${ARMS} arms per database  ($(date '+%H:%M:%S'))"
echo "  Estimated duration: not known. The counters give the work, not the time; the" | tee -a "${LOG}"
echo "  runner caps every arm of every database at 60 minutes." | tee -a "${LOG}"
started=${SECONDS}
for db in ${DATABASES}; do
  # Skip a database that already has a run: run_meta.json names its dataset.
  if grep -qs "\"dataset\": \"${db}\"" "${OUT}"/certified-ranking_*/run_meta.json 2>/dev/null; then
    echo "  ${db}: already in ${OUT}, skipped" | tee -a "${LOG}"
    continue
  fi
  printf '  %s  %s\n' "$(date '+%H:%M:%S')" "${db}" | tee -a "${LOG}"
  env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
      bash run.sh certified-ranking "${db}" --arm-order "${ARM_ORDER}" ${SCHED_FLAG} >>"${LOG}" 2>&1
  code=$?
  [ "${code}" -eq 0 ] || echo "  ${db}: exited ${code}; the check below says what landed." | tee -a "${LOG}"
done
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- one run per database, five arms, times present, same top-20 values"
"${PY}" -c "
import csv, glob, json, os, sys

want = '${DATABASES}'.split()
arms = ${ARMS}
files = sorted(glob.glob(os.path.join('${OUT_NATIVE}', 'certified-ranking_*', 'raw_results.csv')))
if not files:
    raise SystemExit('no certified-ranking run under ${OUT_NATIVE}; the log says why')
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
    meta = json.load(open(os.path.join(os.path.dirname(path), 'run_meta.json'), encoding='utf-8-sig'))
    timed = sum(1 for r in rows if r.get('time_mean_ms', '') != '')
    same = sum(1 for r in rows if r.get('same_top_values_as_direct') == 'true')
    ok = len(rows) == arms and timed == arms and same == arms and meta.get('timing_recorded') is True and meta.get('arm_order', 'forward') == '${ARM_ORDER}' and meta.get('timing_schedule', 'sequential') == '${SCHED_META}'
    print(f'{name:22s} {\"ok  \" if ok else \"FAIL\"}  rows={len(rows)}/{arms}  timed={timed}  same_top_values={same}')
    if meta.get('timing_recorded') is not True:
        print(f'{\"\":22s}       timing_recorded is {meta.get(\"timing_recorded\")!r}: no measurement machine seen')
    bad += 0 if ok else 1
print()
print(f'{len(want) - bad} of {len(want)} databases complete.')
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
