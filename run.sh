#!/usr/bin/env bash
# Run one experiment.
#
#   bash run.sh <experiment> <dataset> [extra flags...]
#
# <dataset> is a base name under datasets/; the script resolves <name>.seq and
# <name>.util for you. Run without arguments to list the experiments.
#
# Written for bash 3.2 so that it works on a stock macOS shell: no associative
# arrays, no mapfile.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLASSES="${ROOT}/core/target/classes"
DATA="${IUNO_DATA_DIR:-${ROOT}/datasets}"
OUT="${IUNO_RESULTS_DIR:-${ROOT}/results}"

EXPERIMENTS="
correctness            RunCorrectness           generates its own inputs
internal-utility-gate  RunGate                  does internal utility change the ranking
non-overlap-baselines  RunNonOverlapBaselines   baselines sharing the conflict relation
degeneracy             RunDegeneracy            uniform quantities collapse to their formula
support-ranking        RunSupportRanking        average utility against support
bound-tightness        RunBoundTightness        how tight the upper bounds are
ablation               RunAblation              flags that must preserve the result set
method-comparison      RunMethodComparison      configurations giving different answers
parameter-sensitivity  RunParameterSensitivity  dependence on parameter choices
scalability            RunScalability           size and sequence-length axes
worst-case             RunWorstCase             generates its own inputs
phase-breakdown        RunPhaseBreakdown        where the time goes
threshold-miss         RunThresholdMiss         patterns lost at a utility threshold
ranking-invariance     RunRankingInvariance     the invariance certificate
rank-shift             RunRankShift             which patterns move, and why
bound-criterion        RunBoundCriterion        is the a priori bound usable
external-baseline      RunExternalBaseline      comparison against MAUE-Miner
"

class_for () {
  echo "${EXPERIMENTS}" | awk -v want="$1" '$1 == want { print $2 }'
}

usage () {
  echo "usage: bash run.sh <experiment> <dataset> [flags...]"
  echo
  echo "experiments:"
  echo "${EXPERIMENTS}" | awk 'NF { d = ""; for (i = 3; i <= NF; i++) d = d $i " "; printf "  %-22s %s\n", $1, d }'
  echo
  echo "datasets (from ${DATA}):"
  if [ -d "${DATA}" ]; then
    find "${DATA}" -name '*.seq' -exec basename {} .seq \; 2>/dev/null | sort | sed 's/^/  /'
  fi
  echo
  echo "If the list is empty, fetch the data first:  bash datasets/pull.sh"
}

[ $# -ge 1 ] || { usage; exit 2; }

EXPERIMENT="$1"; shift
CLASS="$(class_for "${EXPERIMENT}")"
[ -n "${CLASS}" ] || { echo "unknown experiment: ${EXPERIMENT}" >&2; echo >&2; usage >&2; exit 2; }
[ -d "${CLASSES}" ] || { echo "not built yet. Run:  (cd core && mvn -q package)" >&2; exit 3; }

# Two experiments generate their own inputs and take no dataset.
if [ "${EXPERIMENT}" = "correctness" ] || [ "${EXPERIMENT}" = "worst-case" ]; then
  exec java -Xmx8g -cp "${CLASSES}" "iuaunosp.cli.${CLASS}" --out "${OUT}" "$@"
fi

[ $# -ge 1 ] || { echo "missing dataset name" >&2; echo >&2; usage >&2; exit 2; }
DATASET="$1"; shift

SEQ=""
for candidate in "${DATA}/${DATASET}.seq" "${DATA}"/*/"${DATASET}.seq"; do
  if [ -f "${candidate}" ]; then SEQ="${candidate}"; break; fi
done
[ -n "${SEQ}" ] || { echo "dataset not found: ${DATASET}" >&2; echo >&2; usage >&2; exit 1; }

exec java -Xmx8g -cp "${CLASSES}" "iuaunosp.cli.${CLASS}" \
  --sequences "${SEQ}" --utilities "${SEQ%.seq}.util" \
  --dataset "${DATASET}" --out "${OUT}" "$@"
