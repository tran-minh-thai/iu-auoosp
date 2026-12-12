#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# The fourteen-arm ablation again, each arm measured paired with its own reference.
#
#   bash run_ablation_paired.sh
#
# WHY. The ablation measured the reference once, first in the process, and divided every
# arm by it. Measuring arms one after another, the certified-ranking scenario found the arm
# measured first 1.7% to 7.7% slower than the same code measured last, the effect largest on
# databases of 0.3 to 0.8 s per call (iuno-results/20261211-084034-92fe36b against
# 20261211-112950-d4cc103). RunAblation now measures each arm interleaved with a fresh
# measurement of the reference, the order rotating between rounds, and divides by that.
#
# WHICH DATABASES. The five where a call takes under 2 s (RPL7A_geuv, COV_rna07w, baby,
# DNA1_gnomad, COV_rna24w), where the bias was found, plus SIGN (2.9 s) and COV_ivtcov
# (12.8 s) as checks on the claim that longer databases were not affected. The four large
# ones (BMS1, FIFA, ONLINE_RETAIL_II_*) are not re-measured: on the certified-ranking scenario
# their ratios moved by less than 0.05 between the two schedules, and pattern joining alone
# costs 1.5 to 16 hours on them.
#
# PRE-REGISTERED HYPOTHESIS (written before this session ran). On the five short databases,
# arm-over-reference ratios rise against the single-reference run by 0% to 8% (the reference
# was measured first and so inflated). On SIGN and COV_ivtcov every ratio agrees with the old
# run within the noise of the cell.
#
# The run writes into its own tree and is published from there, so a failure leaves
# nothing half-merged into the results.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT=/c/iuoo-ablation-paired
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
LOG="${ROOT}/run-ablation-paired-$(date +%Y%m%d-%H%M%S).log"

ARMS="bound=none,bound=candidate1,posdict,raise,patternjoin,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"
DATABASES="RPL7A_geuv COV_rna07w baby DNA1_gnomad COV_rna24w SIGN COV_ivtcov"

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

{ echo "run_rna_ablation.sh"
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

say "ABLATION -- 14 arms, each paired with its own reference  ($(date '+%H:%M:%S'))"
echo "  Estimated about 1 hour: the old single-reference runs of these seven databases took" | tee -a "${LOG}"
echo "  about 25 minutes, and pairing measures the reference again beside each arm." | tee -a "${LOG}"
echo "  EXTRAPOLATED, not measured." | tee -a "${LOG}"
started=${SECONDS}
# The exit code of this step does not decide anything, and must not. The suite
# refuses a run it has already done -- same experiment, flags, data and code --
# and exits non-zero to say so. That refusal is the right answer when the run is
# already in the tree: re-measuring it would spend the machine on a question
# already answered. What decides is the check below, which reads the tree.
env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
    IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="${ARMS}" \
    IUOO_DATABASES="${DATABASES}" bash run_all_experiments.sh >>"${LOG}" 2>&1
ablation_code=$?
if [ "${ablation_code}" -ne 0 ]; then
  echo "  the ablation step exited ${ablation_code}. That is not decided here:" \
    | tee -a "${LOG}"
  echo "  if the runs are already in the tree the check below will say so, and if" \
    | tee -a "${LOG}"
  echo "  they are not it will say that instead." | tee -a "${LOG}"
fi
printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"

say "CHECK -- fourteen arms, one run, every arm paired with its own reference"
"${PY}" -c "
import csv, glob, os, sys

want = ${#DATABASES} and '''${DATABASES}'''.split()
arms = '''${ARMS}'''.split(',')
files = sorted(glob.glob(os.path.join('''${OUT_NATIVE}''', 'ablation_*', 'raw_results.csv')))
if not files:
    # Say where the answer is instead of stopping at the symptom. The suite
    # writes its own log beside the runs, and when no run appears at all the
    # reason is in there: a database it could not find, a run refused as
    # already done, or a refusal from a gate.
    print('no ablation run under ${OUT_NATIVE}. The suite log says why:')
    print()
    for name in ('runs.tsv', 'output.log', 'environment.md'):
        for path in sorted(glob.glob(os.path.join('''${OUT_NATIVE}''', 'suite_*', name))):
            body = open(path, encoding='utf-8', errors='replace').read().strip()
            print('--- ' + path)
            if not body:
                print('    (empty)')
            else:
                for line in body.splitlines()[-25:]:
                    print('    ' + line)
            print()
    raise SystemExit('nothing to check, and the log above says why')

# Group by database, and record which run directory each row came from. A cell
# that came from a second directory is exactly what this check exists to catch.
seen = {}
for path in files:
    for row in csv.DictReader(open(path, encoding='utf-8-sig')):
        seen.setdefault(row['dataset'], []).append((row, os.path.basename(os.path.dirname(path))))

bad = 0
for name in want:
    rows = seen.get(name, [])
    if not rows:
        print(f'{name:14s} FAIL  no rows at all')
        bad += 1
        continue
    runs = {d for _, d in rows}
    paired = [r for r, _ in rows if r.get('reference_paired') == 'true']
    flags = [r['flag'] for r, _ in rows]
    missing = [a for a in arms if a not in flags]
    over = [r['flag'] for r, _ in rows if r.get('arm_over_time') == 'true']
    ok = len(rows) == len(arms) and not missing and len(runs) == 1 and len(paired) == len(rows)
    print(f'{name:14s} {\"ok  \" if ok else \"FAIL\"}  rows={len(rows)}/{len(arms)}  '
          f'runs={len(runs)}  paired={len(paired)}/{len(rows)}  over_time={len(over)}')
    if missing:
        print(f'{\"\":14s}       missing arms: {\", \".join(missing)}')
    if len(runs) != 1:
        print(f'{\"\":14s}       spread over {len(runs)} run directories: {\", \".join(sorted(runs))}')
    if over:
        print(f'{\"\":14s}       cut by the time budget, reported as a lower bound: {\", \".join(over)}')
    bad += 0 if ok else 1
print()
print(f'{len(want) - bad} of {len(want)} databases have fourteen arms in one run, '
      f'each paired with its own reference.')
sys.exit(1 if bad else 0)
" 2>&1 | tee -a "${LOG}"
if [ "${PIPESTATUS[0]}" -ne 0 ]; then
  die "the run does not meet the condition it was made for, so it is NOT published.
  The ablation step exited ${ablation_code}.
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
