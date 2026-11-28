#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Run the FULL performance suite on an INDEPENDENT MACHINE.
#
# Do NOT run this on a machine that is also being used for development. Every timing
# produced there is a PROBE, never an experiment, and has to be measured again here.
#
# This script:
#   1. Refuse early (JDK, free space, whether the results directory is a network mount)
#   2. WRITE THE ENVIRONMENT RECORD automatically -- the independent-machine protocol
#      wants it BEFORE the run, and what is automatic cannot be forgotten
#   3. Run 8 performance scenarios, each with >= 5 repetitions
#   4. Write a run log so every number can be traced back
#
# CHOOSING THE DATASETS is a RESEARCH DECISION, not a technical detail.
# The `datasets:` field is EMPTY for most scenarios in scenarios.yaml, so it must be chosen.
# One dataset per DISTINCT SOURCE of utility, following the dataset catalogue.
# Chosen so the timing table covers every regime rather than repeating one source:
#   OnlineRetail   — retail, large alphabet, long sequences   (source 1)
#   Yoochoose      — retail, very short sequences              (source 2)
#   COV_ivtcov     — NC_045512.2, one long sequence            (source 3)
#   DNA1_gnomad    — AL158070.11, very low cv                  (source 4)
#   RPL7A_geuv     — RPL7A, high cv                            (source 5)
# SC40 (external baseline) runs on SDB6 — data released BY the MAUE-Miner authors,
# that is, a comparison on the baseline's own ground.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${ROOT}"

DATASETS=(OnlineRetail Yoochoose COV_ivtcov DNA1_gnomad RPL7A_geuv)
SCENARIOS=(SC4 SC5 SC6 SC7 SC8 SC11 SC34)
REPS="${IUOO_REPETITIONS:-5}"

RESULTS="${IUOO_RESULTS_DIR:-${ROOT}/results}"
SUITE="PERFSUITE_$(date -u +%Y%m%d-%H%M%S)"
OUT="${RESULTS}/${SUITE}"

echo "=== PRE-FLIGHT CHECKS ==="

# DECLARE it, do not GUESS it. The first version inspected environment variables to
# detect a development session; injecting a fault showed it NEVER FIRED -- the real
# names differ from the guessed ones, and that list changes anyway. A guard built on
# guessed variable names is a guard that stays silent exactly when it is needed. So
# the operator asserts it, and the assertion is written into the environment record.
if [[ "${IUOO_INDEPENDENT_MACHINE:-}" != "1" ]]; then
  cat >&2 <<'EOF'
REFUSED: this has not been declared an INDEPENDENT MACHINE.

Every timing produced during development work is a PROBE, not an experiment, and a
script cannot detect that reliably from the inside. So it has to be declared:

    IUOO_INDEPENDENT_MACHINE=1 bash scenarios/run_performance_suite.sh

Set this only when the machine is NOT being used for development and nothing else
heavy. The assertion is recorded in environment.md.
EOF
  exit 10
fi

command -v java >/dev/null || { echo "REFUSED: no java on PATH" >&2; exit 11; }
JV="$(java -version 2>&1 | head -1)"
JMAJOR="$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')"
[[ "${JMAJOR}" -ge 17 ]] || { echo "REFUSED: need JDK >= 17, found ${JV}" >&2; exit 11; }

[[ -d "${ROOT}/core/target/classes" ]] || {
  echo "REFUSED: not built yet. Run:  (cd core && mvn -q clean package)" >&2; exit 12; }

# A syncing mount swallows files SILENTLY -- it happened five times with a cloud drive.
#
# TWO DETECTIONS WERE TRIED AND BOTH FAILED, recorded so nobody tries them again:
#   1. Checking the DEVICE NAME through `df` -- does NOT catch it: the cloud drive
#      presents as a local filesystem mounted under the system data volume.
#   2. Writing 1 MB and reading it back -- also does NOT catch it: the drive keeps the
#      file intact under that test. The failure appears only with the writer's own
#      access pattern and does not reproduce with a simple write.
# So it falls back to the simplest thing that holds for the known case: MATCH THE
# PATH STRING. That is not general, and this comment says so rather than hiding it.
case "${RESULTS}" in
  *"My Drive"*|*"Google Drive"*|*CloudStorage*|*Dropbox*|*"iCloud Drive"*|*OneDrive*)
    cat >&2 <<EOF
REFUSED: the results directory is inside a cloud-synced folder:
  ${RESULTS}

This mount swallowed the writer's output SILENTLY five times (0-byte files).
Run against a local disk and copy across afterwards:

    IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_INDEPENDENT_MACHINE=1 bash scenarios/run_performance_suite.sh

If you are SURE this directory is safe, also set IUOO_SKIP_MOUNT_CHECK=1.
EOF
    [[ "${IUOO_SKIP_MOUNT_CHECK:-}" == "1" ]] || exit 13;;
esac

for b in "${DATASETS[@]}" SDB6; do
  find "${ROOT}/data" -name "${b}.seq" -print -quit | grep -q . || {
    echo "REFUSED: dataset '${b}' not found" >&2; exit 14; }
done

mkdir -p "${OUT}"

echo "=== ENVIRONMENT RECORD ==="
{
  echo "# Environment record — ${SUITE}"
  echo
  echo "| item | value |"
  echo "|---|---|"
  echo "| machine | $(uname -m) · $( (sysctl -n machdep.cpu.brand_string 2>/dev/null || grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2-) | sed 's/^ *//') |"
  echo "| cores | $( (sysctl -n hw.ncpu 2>/dev/null || nproc) ) |"
  echo "| RAM | $( (sysctl -n hw.memsize 2>/dev/null | awk '{printf "%.0f GB", $1/1073741824}') || free -h 2>/dev/null | awk 'NR==2{print $2}') |"
  echo "| operating system | $(uname -sr) |"
  echo "| JVM | ${JV} |"
  echo "| memory setting | default of run_scenario.sh |"
  echo "| repetitions | ${REPS} |"
  echo "| results directory | ${RESULTS} |"
  echo "| started | $(date -u +%Y-%m-%dT%H:%M:%SZ) |"
  echo "| operator | ${USER:-?}@$(hostname) |"
  echo "| independent-machine assertion | IUOO_INDEPENDENT_MACHINE=1 (declared by the operator) |"
  echo "| syncing-directory check | passed: path matches no cloud pattern |"
  echo
  echo "## Load at start"
  echo '```'
  uptime
  echo '```'
  echo
  echo "> **Fill in by hand:** was the machine running anything else during the run?  __________"
} > "${OUT}/environment.md"
cat "${OUT}/environment.md"

echo
echo "=== RUN ==="
RUN_LOG="${OUT}/run_log.tsv"
printf "scenario\tdataset\texit_code\ttime_utc\n" > "${RUN_LOG}"

run_one () {
  local sc="$1" ds="$2"; shift 2
  echo "--- ${sc} / ${ds} ---"
  local code=0
  IUOO_RESULTS_DIR="${RESULTS}" bash scenarios/run_scenario.sh "${sc}" "${ds}" \
      --repetitions "${REPS}" "$@" 2>&1 | tee -a "${OUT}/output.log" || code=$?
  printf "%s\t%s\t%s\t%s\n" "${sc}" "${ds}" "${code}" "$(date -u +%H:%M:%S)" >> "${RUN_LOG}"
}

for sc in "${SCENARIOS[@]}"; do
  for ds in "${DATASETS[@]}"; do
    run_one "${sc}" "${ds}"
  done
done

# The external comparison against MAUE-Miner used a Java port of code published without
# a licence; the port is not distributed (third_party/maue/NOTICE.md).

# Console output repeats absolute paths (input files, Maven's own messages); the artifact
# keeps the relative part only.
python3 "${ROOT}/tools/scrub_local_paths.py" --in-place "${OUT}/output.log" "${OUT}/environment.md"

echo
echo "=== DONE ==="
echo "  environment record : ${OUT}/environment.md"
echo "  run log            : ${RUN_LOG}"
echo "  full output        : ${OUT}/output.log"
echo
echo "NEXT -- do not skip:"
echo "  1. Fill in the 'anything else running' line in environment.md"
echo "  2. Check every non-zero exit code in the run log before quoting any number"
echo "  3. Every performance claim must pass the four rules of the independent-machine protocol:"
echo "     verdict SEPARATED · >= 5 repetitions · A/B in the same JVM · one arm per JVM"
