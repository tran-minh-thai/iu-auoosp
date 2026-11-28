#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Pull, build and run every session that is still owed, one after another.
#
# Sequential on purpose. Two runs once overlapped for their whole duration and
# both sets of timings were void, so nothing here goes to the background and
# nothing ends in `&`. A chain is not two commands at once.
#
#   bash run_pending_sessions.sh
#
# Everything is logged to results-pending-<timestamp>.log beside this script, and
# the run stops at the first failure rather than carrying on into hours of work
# whose output would be unusable.
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${ROOT}"
LOG="${ROOT}/run-pending-$(date +%Y%m%d-%H%M%S).log"
ARMS_13="bound=none,bound=candidate1,posdict,raise,incdp,matching2,reachable-extensions,lemmaA=endpoints,feasibility-test,parent-link,index-intersection,bitset-lemmaA,primitive-table"

say () { printf '\n=== %s ===\n' "$*" | tee -a "${LOG}"; }
die () { printf '\nSTOPPED: %s\n' "$*" | tee -a "${LOG}"; exit 1; }

run_step () {           # run_step <label> <command...>
  local label="$1"; shift
  say "${label}  ($(date '+%H:%M:%S'))"
  local started=${SECONDS}
  if ! "$@" >>"${LOG}" 2>&1; then
    die "${label} failed after $(( (SECONDS - started) / 60 )) min. See ${LOG}"
  fi
  printf '  done in %d min\n' "$(( (SECONDS - started) / 60 ))" | tee -a "${LOG}"
}

{
  echo "run_pending_sessions.sh"
  echo "started : $(date '+%Y-%m-%d %H:%M:%S %z')"
  echo "host    : $(hostname)"
  echo "root    : ${ROOT}"
} > "${LOG}"

# ---------------------------------------------------------------- update
say "UPDATE AND BUILD"
git pull >>"${LOG}" 2>&1 || die "git pull failed. Fix that first; running an old
tree would stamp a commit that does not describe the code."
PATH="${ROOT}/apache-maven-3.9.16/bin:$PATH" bash run.sh build clean >>"${LOG}" 2>&1 \
  || die "build failed. See ${LOG}"
echo "  commit: $(git rev-parse --short HEAD)" | tee -a "${LOG}"

# The pull is only proved by the data it was supposed to bring. Checking for the
# two newest datasets separates "pull did not arrive" from every other cause,
# which a single vague message would not.
for d in datasets/nettree/COV_rna24w.seq datasets/nettree/COV_rna07w.seq; do
  [ -f "${d}" ] || die "${ROOT}/${d} is missing, so the pull did not bring the
data these sessions need. Run: cd ${ROOT} && git pull"
done
echo "  datasets present" | tee -a "${LOG}"

# ---------------------------------------------------------------- BMS1
run_step "SESSION 5 -- BMS1, 13 arms, no pattern join (20-40 min)" \
  env IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 \
      IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="${ARMS_13}" \
      IUOO_DATABASES="BMS1" bash run_all_experiments.sh

# Checked here, not at the end. If the build were stale the new columns would be
# absent, and finding that out after five more hours costs those hours.
say "COLUMN CHECK -- arm_order must be present and run 1..n"
python -c "
import csv, glob, os, sys
found = False
for d in sorted(glob.glob('/c/iuoo-bms1/ablation_*')):
    p = os.path.join(d, 'raw_results.csv')
    if not os.path.exists(p):
        continue
    rows = list(csv.DictReader(open(p, encoding='utf-8-sig')))
    if not rows:
        continue
    found = True
    if 'arm_order' not in rows[0]:
        sys.exit('arm_order is absent -- the tree that ran is older than the '
                 'change that adds it. Pull and rebuild.')
    order = [int(r['arm_order']) for r in rows]
    ok = order == list(range(1, len(order) + 1))
    print(os.path.basename(d), 'arm_order', order, '| 1..n:', ok)
    print('  elapsed marks:', [r['arm_elapsed_since_run_start_ms'] for r in rows])
    if not ok:
        sys.exit('arm_order is not 1..n, so the order was not recorded as run.')
if not found:
    sys.exit('no ablation results under /c/iuoo-bms1 -- session 5 wrote nothing.')
" 2>&1 | tee -a "${LOG}" || die "the new columns were not written. See above."

run_step "SESSION 6 -- BMS1, pattern join alone, 2 repetitions (1-1.5 h)" \
  env IUOO_RESULTS_DIR=/c/iuoo-bms1 IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 \
      IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" \
      IUOO_DATABASES="BMS1" bash run_all_experiments.sh

# ---------------------------------------------------------------- rna pair
run_step "SESSION 7 -- the two measured-quantity genomes, table and regime (10-20 min)" \
  env IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 \
      IUOO_EXPERIMENTS="internal-utility-gate regime-probe support-ranking" \
      IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh

run_step "SESSION 8 -- the two genomes, 13 arms (1-2 h, extrapolated not measured)" \
  env IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 \
      IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="${ARMS_13}" \
      IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh

run_step "SESSION 9 -- the two genomes, pattern join alone (duration unknown)" \
  env IUOO_RESULTS_DIR=/c/iuoo-rna IUOO_DEDICATED_MACHINE=1 IUOO_REPETITIONS=2 \
      IUOO_EXPERIMENTS=ablation IUOO_ABLATION_ARMS="patternjoin" \
      IUOO_DATABASES="COV_rna24w COV_rna07w" bash run_all_experiments.sh

# ---------------------------------------------------------------- idle check
say "WAS THE MACHINE IDLE AT EACH START"
grep -A8 "Load at the start" /c/iuoo-bms1/suite_*/environment.md \
     /c/iuoo-rna/suite_*/environment.md 2>/dev/null \
  | grep -iE "cpu load|java" | tee -a "${LOG}"
echo "  A 'java' line above means a session overlapped another; its timings are void." \
  | tee -a "${LOG}"

# ---------------------------------------------------------------- publish
run_step "PUBLISH results" bash -c \
  'bash push_results.sh /c/iuoo-bms1 && bash push_results.sh /c/iuoo-rna'

say "ALL SESSIONS DONE  ($(date '+%H:%M:%S'), $(( SECONDS / 60 )) min total)"
echo "Report back: the cpu load and java lines above, the column check, and this log:" | tee -a "${LOG}"
echo "  ${LOG}" | tee -a "${LOG}"
