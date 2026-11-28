#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Two follow-up runs, sequential.
#
#   bash run_followup.sh
#
# 1. Session 7, which never ran. Its experiment names had been passed
#    comma-separated; the list is split on whitespace, so they arrived as one
#    name that matches nothing. run.sh refused it and the suite swallowed the
#    refusal, because it read $? after a pipe and got tee's status instead.
#    Both are fixed; the names below are separated by spaces.
#
# 2. A repeat of one ablation. In its first run, eight of thirteen arms read
#    below one and were marked separable, clustered at 0.85-0.89. The arm order
#    is recorded now and rules out the cause found earlier -- no long arm ran
#    before them, the gaps are all one to three seconds. The cause is unknown, so
#    the question this run answers is narrow: do those eight cells come back the
#    same? Nothing goes into the paper from them until they do.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
LOG="${ROOT}/run-followup-$(date +%Y%m%d-%H%M%S).log"

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
die () { printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"; exit 1; }

run_step () {
  local label="$1"; shift
  say "${label}  ($(date '+%H:%M:%S'))"
  local started=${SECONDS}
  if ! "$@" >>"${LOG}" 2>&1; then
    die "${label} failed after $(( (SECONDS - started) / 60 )) min. See ${LOG}"
  fi
  printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"
}

{ echo "run_followup.sh"; echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"; } > "${LOG}"

say "UPDATE AND BUILD"
git pull >>"${LOG}" 2>&1 || die "git pull failed."
PATH="${ROOT}/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean >>"${LOG}" 2>&1 \
  || die "build failed. See ${LOG}"
echo "  commit: $(git rev-parse --short HEAD)" | tee -a "${LOG}"

run_step "SESSION 7 (retry) -- dataset table and regime for the two genomes (10-20 min)" \
  env IUOO_RESULTS_DIR=/c/iuoo-rna7 IUOO_DEDICATED_MACHINE=1 \
      IUOO_EXPERIMENTS="internal-utility-gate regime-probe support-ranking" \
      IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh

# A separate tree, and forced. The runner refuses a run it has already done --
# same experiment, flags, data and code -- because repeating it usually only adds
# a second number for a question already answered. Here the repetition IS the
# question, which is the case the flag exists for.
run_step "REPEAT -- COV_rna07w, 13 arms, into its own tree (about 5 min)" \
  env IUOO_RESULTS_DIR=/c/iuoo-rna07-repeat IUOO_DEDICATED_MACHINE=1 IUOO_FORCE=1 \
      IUOO_EXPERIMENTS=ablation \
      IUOO_ABLATION_ARMS="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table" \
      IUOO_DATABASES="COV_rna07w" bash run_all_experiments.sh

say "DO THE EIGHT CELLS COME BACK THE SAME"
python -c "
import csv, glob, os
first = 'iuno-results/20260824-145528/ablation_20260824-215318-880/raw_results.csv'
again = sorted(glob.glob('/c/iuoo-rna07-repeat/ablation_*/raw_results.csv'))
if not os.path.exists(first) or not again:
    raise SystemExit('one of the two runs is missing, so there is nothing to compare')
a = {r['flag']: r for r in csv.DictReader(open(first, encoding='utf-8-sig'))}
b = {r['flag']: r for r in csv.DictReader(open(again[-1], encoding='utf-8-sig'))}
shared = sorted(set(a) & set(b))
print(f'{\"arm\":22s} {\"first\":>9s} {\"again\":>9s}   verdicts')
same = 0
for f in shared:
    x, y = float(a[f]['wall_ratio_arm_over_reference']), float(b[f]['wall_ratio_arm_over_reference'])
    agree = a[f]['separation'] == b[f]['separation']
    same += agree
    print(f'{f:22s} {x:9.4f} {y:9.4f}   {a[f][\"separation\"]} / {b[f][\"separation\"]}'
          + ('' if agree else '   <-- disagree'))
print(f'\n{same} of {len(shared)} arms agree on the verdict.')
print('Cells that disagree are not settled and must not be quoted.')
" 2>&1 | tee -a "${LOG}" || die "the comparison could not run. See ${LOG}"

run_step "PUBLISH" bash -c \
  'bash push_results.sh /c/iuoo-rna7 && bash push_results.sh /c/iuoo-rna07-repeat'

say "DONE  ($(date '+%H:%M:%S'), $(( SECONDS / 60 )) min total)"
echo "Report back: the comparison table above and this log:" | tee -a "${LOG}"
echo "  ${LOG}" | tee -a "${LOG}"
