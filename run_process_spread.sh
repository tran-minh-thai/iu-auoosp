#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# How much a ratio moves from one JVM to the next: the same measurements repeated in five
# fresh processes on the five short databases.
#
#   bash run_process_spread.sh
#
# WHY. Between two sessions on unchanged code, the direct arm of the certified ranking moved
# by up to 17% (DNA1_gnomad 817 -> 682 ms) and certified-item over direct on DNA1_gnomad read
# 0.733, 0.752, 0.746 and 0.841 in four sessions. The intervals the tables print come from the
# repetitions inside ONE process, so they cannot see this. Here the process is the unit.
#
# WHAT RUNS, per process p = 1..5 and per database (RPL7A_geuv, COV_rna07w, baby,
# DNA1_gnomad, COV_rna24w), each a fresh JVM:
#   - ablation, 14 arms, each paired with its own reference         (label p<p>)
#   - certified-ranking, 5 arms, interleaved                          (label p<p>)
#   - certified-ranking, only direct and certified-item, interleaved  (label p<p>sub)
# The last one separates two explanations of the drift: if the other arms in the process
# change the compiled code shared with direct and item, item over direct differs between the
# 5-arm and the 2-arm runs; if the drift is the state of the process, it does not, and the
# spread is the same in both.
#
# PRE-REGISTERED HYPOTHESES (written before this session ran).
#  H1. For every ratio, the spread across the five processes is larger than the interval
#      computed inside one process on at least some cells: the in-process interval
#      understates the error.
#  H2. Certified-item over direct has the same mean in the 5-arm and the 2-arm runs within
#      the spread across processes (drift from process state, not from the other arms).
#
# ORDER. Processes outer, databases inner, so a slow drift of the machine over the session
# spreads over every database instead of landing on one. A (process, database, kind) that
# already has a run in the output tree is skipped, so running again continues.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT="${SPREAD_OUT:-/c/iuoo-process-spread}"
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
LOG="${ROOT}/run-process-spread-$(date +%Y%m%d-%H%M%S).log"

DATABASES="${SPREAD_DATABASES:-RPL7A_geuv COV_rna07w baby DNA1_gnomad COV_rna24w}"
PROCESSES="${SPREAD_PROCESSES:-5}"
ABL_ARMS="bound=none,bound=candidate1,posdict,raise,patternjoin,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"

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

{ echo "run_process_spread.sh"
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

say "MEASURE -- ${PROCESSES} processes x 5 databases x 3 kinds  ($(date '+%H:%M:%S'))"
echo "  Estimated about 90 minutes: one process of the five databases took about 16 minutes" | tee -a "${LOG}"
echo "  for the two scenarios on 2026-12-12, plus the 2-arm run. EXTRAPOLATED, not measured." | tee -a "${LOG}"
started=${SECONDS}
have () {  # have <scenario> <label> <db>
  grep -qs "\"dataset\": \"$3\"" "${OUT}"/$1_*_$2/run_meta.json 2>/dev/null
}
p=1
while [ "${p}" -le "${PROCESSES}" ]; do
  for db in ${DATABASES}; do
    if have ablation "p${p}" "${db}"; then echo "  p${p} ${db} ablation: done, skipped" | tee -a "${LOG}"; else
      printf '  %s  p%s %s ablation\n' "$(date '+%H:%M:%S')" "${p}" "${db}" | tee -a "${LOG}"
      env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 bash run.sh ablation "${db}" \
          --arms "${ABL_ARMS}" --label "p${p}" >>"${LOG}" 2>&1 \
        || echo "  p${p} ${db} ablation exited $?; the check below says what landed." | tee -a "${LOG}"
    fi
    if have certified-ranking "p${p}" "${db}"; then echo "  p${p} ${db} certified 5 arms: done, skipped" | tee -a "${LOG}"; else
      printf '  %s  p%s %s certified 5 arms\n' "$(date '+%H:%M:%S')" "${p}" "${db}" | tee -a "${LOG}"
      env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 bash run.sh certified-ranking "${db}" \
          --label "p${p}" >>"${LOG}" 2>&1 \
        || echo "  p${p} ${db} certified exited $?; the check below says what landed." | tee -a "${LOG}"
    fi
    if have certified-ranking "p${p}sub" "${db}"; then echo "  p${p} ${db} certified 2 arms: done, skipped" | tee -a "${LOG}"; else
      printf '  %s  p%s %s certified 2 arms\n' "$(date '+%H:%M:%S')" "${p}" "${db}" | tee -a "${LOG}"
      env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 bash run.sh certified-ranking "${db}" \
          --arms direct,certified-item --label "p${p}sub" >>"${LOG}" 2>&1 \
        || echo "  p${p} ${db} certified 2 arms exited $?; the check below says what landed." | tee -a "${LOG}"
    fi
  done
  p=$((p + 1))
done
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- every (process, database, kind) present once, timed, results unchanged"
"${PY}" -c "
import csv, glob, json, os, sys

out = '${OUT_NATIVE}'
dbs = '${DATABASES}'.split()
procs = int('${PROCESSES}')
kinds = [('ablation', '', 14), ('certified-ranking', '', 5), ('certified-ranking', 'sub', 2)]
bad = 0
for db in dbs:
    for scen, suffix, nrows in kinds:
        got = 0
        for p in range(1, procs + 1):
            runs = []
            for meta_path in glob.glob(os.path.join(out, f'{scen}_*_p{p}{suffix}', 'run_meta.json')):
                meta = json.load(open(meta_path, encoding='utf-8'))
                if meta.get('dataset') == db:
                    runs.append((meta, os.path.join(os.path.dirname(meta_path), 'raw_results.csv')))
            if len(runs) != 1:
                print(f'{db:12s} {scen}{suffix} p{p}: FAIL {len(runs)} runs (want 1)')
                bad += 1
                continue
            meta, path = runs[0]
            rows = list(csv.DictReader(open(path, encoding='utf-8-sig'))) if os.path.exists(path) else []
            if scen == 'ablation':
                ok = (len(rows) == nrows and all(r.get('reference_paired') == 'true' and r.get('arm_ms_each') for r in rows)
                      and meta.get('timing_schedule') == 'paired-interleaved-reference')
            else:
                ok = (len(rows) == nrows and all(r.get('time_ms_each') and r.get('same_top_values_as_direct') == 'true' for r in rows)
                      and meta.get('timing_schedule') == 'interleaved-rotating' and meta.get('timing_recorded') is True)
            if not ok:
                print(f'{db:12s} {scen}{suffix} p{p}: FAIL rows={len(rows)}/{nrows}')
                bad += 1
            else:
                got += 1
        print(f'{db:12s} {scen + suffix:22s} {got}/{procs} processes ok')
print()
print('all present' if bad == 0 else f'{bad} missing or failed')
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
