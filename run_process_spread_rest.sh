#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# The rest of the spread across processes: every database the five-database session
# (run_process_spread.sh) did not cover, so that every ratio in the ablation table and in
# the certified ranking is a mean over fresh JVMs with an interval across them.
#
#   bash run_process_spread_rest.sh
#
# FOUR STAGES, each written to its own subdirectory of the output tree and published (commit
# and push) as soon as it passes its check, so a long session loses at most one stage:
#   s1        SIGN, COV_ivtcov: ablation, 14 arms paired, 5 processes;
#             certified ranking, 5 arms interleaved, 5 processes          ~4 h
#   s2        BMS1, FIFA, ONLINE_RETAIL_II_QTY, ONLINE_RETAIL_II_ALL:
#             certified ranking, 5 arms interleaved, 5 processes          ~9 h
#   s3-p1..3  the same four databases: ablation, 13 arms paired (no pattern join),
#             one process per stage                                       ~12 h each
# All times EXTRAPOLATED from earlier runs on this machine, not measured.
#
# Running it again continues: a (process, database, kind) that already has a run anywhere in
# the output tree is skipped, and a stage that is marked published is not published again.
#
# PRE-REGISTERED HYPOTHESES (written before this session ran).
#  H3. The spread across processes of the ablation ratios is smaller on the four large
#      databases than on the five short ones (median standard deviation of the log-ratio
#      below the short databases' 1.9%): longer calls average out the state of a process.
#  H4. As on the short databases, the old ablation values of the four large databases, each
#      measured against one reference taken first, lie mostly below the new means: the
#      reference measured first was slow.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT="${SPREAD_OUT:-/c/iuoo-process-spread-rest}"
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
LOG="${ROOT}/run-process-spread-rest-$(date +%Y%m%d-%H%M%S).log"

MID_DBS="${SPREAD_MID:-SIGN COV_ivtcov}"
LARGE_DBS="${SPREAD_LARGE:-BMS1 FIFA ONLINE_RETAIL_II_QTY ONLINE_RETAIL_II_ALL}"
DATABASES="${MID_DBS} ${LARGE_DBS}"
CERT_PROCESSES="${SPREAD_CERT_PROCESSES:-5}"
LARGE_ABL_PROCESSES="${SPREAD_LARGE_PROCESSES:-3}"
ARMS14="bound=none,bound=candidate1,posdict,raise,patternjoin,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"
# The pattern-join arm is left out on the large databases: one paired run of it costs
# 1.5 to 16 hours there, and its 27x-448x ratio is already measured with 5 repetitions.
ARMS13="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"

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

{ echo "run_process_spread_rest.sh"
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

have () {  # have <scenario> <label> <db>: a run anywhere under the output tree
  grep -qs "\"dataset\": \"$3\"" "${OUT}"/*/$1_*_$2/run_meta.json 2>/dev/null
}
run_one () {  # run_one <stage dir> <scenario> <label> <db> [extra args...]
  local dir="$1" scen="$2" label="$3" db="$4"; shift 4
  if have "${scen}" "${label}" "${db}"; then
    echo "  ${label} ${db} ${scen}: done, skipped" | tee -a "${LOG}"; return
  fi
  printf '  %s  %s %s %s\n' "$(date '+%H:%M:%S')" "${label}" "${db}" "${scen}" | tee -a "${LOG}"
  env IUOO_RESULTS_DIR="${dir}" IUOO_DEDICATED_MACHINE=1 bash run.sh "${scen}" "${db}" \
      "$@" --label "${label}" >>"${LOG}" 2>&1 \
    || echo "  ${label} ${db} ${scen} exited $?; the check below says what landed." | tee -a "${LOG}"
}
check_stage () {  # check_stage <stage dir> <spec>; spec = "scenario:db:label:rows ..."
  "${PY}" -c "
import csv, glob, json, os, sys
d = sys.argv[1]
bad = 0
for item in sys.argv[2].split():
    scen, db, label, nrows = item.split(':')
    runs = []
    for mp in glob.glob(os.path.join(d, f'{scen}_*_{label}', 'run_meta.json')):
        meta = json.load(open(mp, encoding='utf-8'))
        if meta.get('dataset') == db:
            runs.append((meta, os.path.join(os.path.dirname(mp), 'raw_results.csv')))
    if len(runs) != 1:
        print(f'  {db:22s} {scen:18s} {label}: FAIL {len(runs)} runs (want 1)'); bad += 1; continue
    meta, path = runs[0]
    rows = list(csv.DictReader(open(path, encoding='utf-8-sig'))) if os.path.exists(path) else []
    if scen == 'ablation':
        ok = (len(rows) == int(nrows) and meta.get('timing_schedule') == 'paired-interleaved-reference'
              and all(r.get('reference_paired') == 'true' and r.get('arm_ms_each') for r in rows))
    else:
        ok = (len(rows) == int(nrows) and meta.get('timing_schedule') == 'interleaved-rotating'
              and all(r.get('time_ms_each') and r.get('same_top_values_as_direct') == 'true' for r in rows))
    print(f'  {db:22s} {scen:18s} {label}: ' + ('ok' if ok else f'FAIL rows={len(rows)}/{nrows}'))
    bad += 0 if ok else 1
print('stage complete' if bad == 0 else f'{bad} missing or failed')
sys.exit(1 if bad else 0)
" "$(cygpath -m "$1" 2>/dev/null || echo "$1")" "$2" 2>&1 | tee -a "${LOG}"
  return "${PIPESTATUS[0]}"
}
publish_stage () {  # publish_stage <stage dir>
  local dir="$1"
  if [ -e "${dir}/.published" ]; then echo "  $(basename "${dir}"): already published" | tee -a "${LOG}"; return; fi
  bash push_results.sh "${dir}" >>"${LOG}" 2>&1 || die "publishing $(basename "${dir}") failed. See ${LOG}"
  git fetch -q origin >>"${LOG}" 2>&1 || die "results committed but could not reach the remote to confirm."
  [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main 2>/dev/null || echo none)" ] \
    || die "the results of $(basename "${dir}") are committed but NOT on the remote. Run: git push origin HEAD"
  date '+%Y-%m-%d %H:%M:%S' > "${dir}/.published"
  echo "  $(basename "${dir}") pushed: $(git log --oneline -1)" | tee -a "${LOG}"
}
stage () {  # stage <name> <spec>; the runs of the spec, then check, then publish
  local name="$1" spec="$2" dir="${OUT}/$1" item scen db label rows extra
  mkdir -p "${dir}"
  say "STAGE ${name}  ($(date '+%H:%M:%S'))"
  if [ -e "${dir}/.published" ]; then echo "  already published, skipped" | tee -a "${LOG}"; return; fi
  for item in ${spec}; do
    IFS=: read -r scen db label rows <<<"${item}"
    if [ "${scen}" = "ablation" ]; then
      if [ "${rows}" = 14 ]; then extra="${ARMS14}"; else extra="${ARMS13}"; fi
      run_one "${dir}" ablation "${label}" "${db}" --arms "${extra}"
    else
      run_one "${dir}" certified-ranking "${label}" "${db}"
    fi
  done
  say "CHECK ${name}"
  check_stage "${dir}" "${spec}" || die "stage ${name} does not meet its condition, so it is NOT published.
  The runs are left at ${dir}. Run this script again to retry what is missing."
  publish_stage "${dir}"
}

# Processes outer, databases inner, inside every stage.
spec=""; p=1
while [ "${p}" -le "${CERT_PROCESSES}" ]; do
  for db in ${MID_DBS}; do spec="${spec} ablation:${db}:p${p}:14 certified-ranking:${db}:p${p}:5"; done
  p=$((p + 1))
done
stage s1 "${spec}"

spec=""; p=1
while [ "${p}" -le "${CERT_PROCESSES}" ]; do
  for db in ${LARGE_DBS}; do spec="${spec} certified-ranking:${db}:p${p}:5"; done
  p=$((p + 1))
done
stage s2 "${spec}"

p=1
while [ "${p}" -le "${LARGE_ABL_PROCESSES}" ]; do
  spec=""
  for db in ${LARGE_DBS}; do spec="${spec} ablation:${db}:p${p}:13"; done
  stage "s3-p${p}" "${spec}"
  p=$((p + 1))
done

say "DONE  ($(date '+%H:%M:%S'), $(( SECONDS / 60 )) min total)"
echo "Every stage passed its check and is on the remote. Report back this log:" | tee -a "${LOG}"
echo "  ${LOG}" | tee -a "${LOG}"
