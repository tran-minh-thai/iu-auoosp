#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# The one measurement RPL7A still needs: the internal-utility gate.
#
#   bash run_rpl7a_gate.sh
#
# WHY THIS ONE HAS TO RUN HERE. Three figures now cover eleven databases, but the
# ranking numbers in the prose -- Jaccard and the rank correlation -- come from
# this scenario, which covers ten and has never been run for RPL7A. The scenario
# writes sixteen wall-clock columns beside those two, and a row is classified by
# its weakest column, so the whole row is machine-dependent. The comparison
# columns alone would reproduce anywhere; the row would not.
#
# The run writes into its own tree and is published from there, so a failure
# leaves nothing half-merged into the results.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
OUT=/c/iuoo-rpl7a-gate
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
LOG="${ROOT}/run-rpl7a-gate-$(date +%Y%m%d-%H%M%S).log"

DATABASES="RPL7A_geuv"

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

{ echo "run_rpl7a_gate.sh"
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

say "INTERNAL-UTILITY GATE -- RPL7A  ($(date '+%H:%M:%S'))"
echo "  Estimated a few minutes. That is EXTRAPOLATED from the other ten runs of" | tee -a "${LOG}"
echo "  this scenario, not measured here: RPL7A is one sequence of 3000 positions" | tee -a "${LOG}"
echo "  over an alphabet of four, the small end of the ten." | tee -a "${LOG}"
started=${SECONDS}
# The exit code of this step does not decide anything, and must not. The suite
# refuses a run it has already done -- same experiment, flags, data and code --
# and exits non-zero to say so. That refusal is the right answer when the run is
# already in the tree: re-measuring it would spend the machine on a question
# already answered. What decides is the check below, which reads the tree.
env IUOO_RESULTS_DIR="${OUT}" IUOO_DEDICATED_MACHINE=1 \
    IUOO_EXPERIMENTS=internal-utility-gate \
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

say "CHECK -- RPL7A present at every k the other databases use"
"${PY}" -c "
import csv, glob, os, sys

want = '''${DATABASES}'''.split()
# The k values every other database in this scenario was measured at. A run
# covering only some of them cannot sit in the same column as the others.
ks = ['10', '20', '50', '100']
files = sorted(glob.glob(os.path.join('''${OUT_NATIVE}''',
                                      '*internal-utility-gate*', 'raw_results.csv')))
if not files:
    print('no gate run under ${OUT_NATIVE}. The suite log says why:')
    print()
    for name in ('runs.tsv', 'output.log', 'environment.md'):
        for path in sorted(glob.glob(os.path.join('''${OUT_NATIVE}''', 'suite_*', name))):
            body = open(path, encoding='utf-8', errors='replace').read().strip()
            print('--- ' + path)
            for line in (body.splitlines()[-25:] or ['(empty)']):
                print('    ' + line)
            print()
    raise SystemExit('nothing to check, and the log above says why')

seen = {}
for path in files:
    for row in csv.DictReader(open(path, encoding='utf-8-sig')):
        seen.setdefault(row['dataset'], {})[row.get('k')] = row

bad = 0
for name in want:
    rows = seen.get(name, {})
    missing = [k for k in ks if k not in rows]
    print(name.ljust(14) + ('ok  ' if not missing else 'FAIL')
          + '  k values ' + str(len(rows)) + '/' + str(len(ks)))
    if missing:
        print(' ' * 14 + '       missing k: ' + ', '.join(missing))
    else:
        for k in ks:
            r = rows[k]
            print(' ' * 14 + '       k=' + k.rjust(4)
                  + '  jaccard=' + str(r.get('jaccard_topk'))
                  + '  tau=' + str(r.get('kendall_tau_b_over_union')))
    bad += 0 if not missing else 1
print()
print(str(len(want) - bad) + ' of ' + str(len(want)) + ' databases cover every k.')
sys.exit(1 if bad else 0)
" 2>&1 | tee -a "${LOG}"
if [ "${PIPESTATUS[0]}" -ne 0 ]; then
  die "the run does not meet the condition it was made for, so it is NOT published.
  The gate step exited ${ablation_code}.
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
