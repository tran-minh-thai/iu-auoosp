#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# The pattern-join ablation arm with five repetitions on the three databases where it
# has fewer: BMS1, FIFA and ONLINE_RETAIL_II_QTY.
#
#   bash run_patternjoin_repeats.sh
#
# WHY. In the published ablation tables the arm that disables pattern join has 3 timed
# repetitions on BMS1 and 2 on FIFA and ONLINE_RETAIL_II_QTY; every other cell has 5 or
# more. This session measures that arm again with 5, each in a run of its own against
# its own reference, and nothing is merged into the earlier runs.
#
# WHY THE BUDGET IS RAISED. The runner abandons an arm's remaining repetitions once the
# arm has used (arm-budget-multiplier x the reference mean) of wall time, warm-ups
# included. The default is 1000. Three warm-ups and five repetitions cost eight calls,
# which on ONLINE_RETAIL_II_QTY (about 139 x the reference per call) is about 1100 x the
# reference: the default would cut that run short again. 8000 leaves a margin of several
# times on all three databases and still bounds a run that has gone wrong. The multiplier
# is written into every row of the artifact.
#
# ORDER. Shortest first. A database that already has a run in the output tree is skipped,
# so running the command again after an interruption continues instead of repeating.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT="${PATTERNJOIN_OUT:-/c/iuoo-patternjoin-repeats}"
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
LOG="${ROOT}/run-patternjoin-repeats-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${PATTERNJOIN_DATABASES:-BMS1 FIFA ONLINE_RETAIL_II_QTY}"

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

{ echo "run_patternjoin_repeats.sh"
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

say "MEASURE -- pattern-join arm, 5 repetitions  ($(date '+%H:%M:%S'))"
echo "  Estimated duration: about 25 hours in all (BMS1 about 1.5, FIFA about 8, ONLINE_RETAIL_II_QTY" | tee -a "${LOG}"
echo "  about 15). EXTRAPOLATED from the single repetition already published, not measured." | tee -a "${LOG}"
started=${SECONDS}
for db in ${DATABASES}; do
  if grep -qs "\"dataset\": \"${db}\"" "${OUT}"/ablation_*/run_meta.json 2>/dev/null; then
    echo "  ${db}: already in ${OUT}, skipped" | tee -a "${LOG}"
    continue
  fi
  printf '  %s  %s\n' "$(date '+%H:%M:%S')" "${db}" | tee -a "${LOG}"
  env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
      bash run.sh ablation "${db}" --arms patternjoin --repetitions 5 \
          --arm-budget-multiplier 8000 >>"${LOG}" 2>&1
  code=$?
  [ "${code}" -eq 0 ] || echo "  ${db}: exited ${code}; the check below says what landed." | tee -a "${LOG}"
done
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- one run per database, one arm, 5 repetitions each side, not cut by the budget"
"${PY}" -c "
import csv, glob, os, sys

want = '${DATABASES}'.split()
files = sorted(glob.glob(os.path.join('${OUT_NATIVE}', 'ablation_*', 'raw_results.csv')))
if not files:
    raise SystemExit('no ablation run under ${OUT_NATIVE}; the log says why')
seen = {}
for path in files:
    for row in csv.DictReader(open(path, encoding='utf-8-sig')):
        seen.setdefault(row['dataset'], []).append((row, os.path.basename(os.path.dirname(path))))
bad = 0
for name in want:
    rows = seen.get(name, [])
    if len(rows) != 1:
        print(f'{name:22s} FAIL  {len(rows)} rows (want exactly 1)')
        bad += 1
        continue
    r, run = rows[0]
    ok = (r['flag'] == 'patternjoin' and r['arm_repetitions'] == '5'
          and r['reference_repetitions'] == '5' and r.get('arm_over_time') != 'true')
    print(f'{name:22s} {\"ok  \" if ok else \"FAIL\"}  arm_repetitions={r[\"arm_repetitions\"]}  '
          f'reference_repetitions={r[\"reference_repetitions\"]}  over_time={r.get(\"arm_over_time\")}  ({run})')
    bad += 0 if ok else 1
print()
print(f'{len(want) - bad} of {len(want)} databases have the arm with 5 repetitions.')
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
