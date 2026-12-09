#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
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

# The IUNO_ prefix became IUOO_ when the algorithm was renamed. A command saved
# before that would otherwise fail with a message about something else -- the
# machine-not-declared refusal, say -- and send the reader looking in the wrong
# place. Accept the old names for now, and say so.
for _old in IUNO_DEDICATED_MACHINE IUNO_RESULTS_DIR IUNO_DATABASES IUNO_EXPERIMENTS \
            IUNO_ABLATION_ARMS IUNO_REPETITIONS IUNO_DATA_DIR IUNO_FORCE \
            IUNO_SKIP_SYNC_CHECK; do
  _new="IUOO_${_old#IUNO_}"
  # ${VAR+set} asks whether the variable is DEFINED, not whether it is non-empty.
  # An empty IUNO_DATABASES means "no database", and testing for non-empty would
  # drop that meaning and fall back to the full list -- the same mistake the
  # ${VAR:-default} form made one level down.
  if [ -n "${!_old+set}" ] && [ -z "${!_new+set}" ]; then
    export "${_new}=${!_old}"
    echo "NOTE: ${_old} is the old name; using it as ${_new}." >&2
  fi
done

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLASSES="${ROOT}/core/target/classes"
DATA="${IUOO_DATA_DIR:-${ROOT}/datasets}"
# Where the artifact goes. This used to default to results/, a directory that has
# no role: the timings from the measurement machine live in iuno-results/, the
# machine-independent counts in results-invariant/, and everything measured while
# writing code in results-probe/. A forgotten variable therefore wrote a timing
# into a fourth tree that no reader looks in and no schema constrains, and
# run_all_experiments.sh refusing to run off the measurement machine did not stop
# it, because this script can be called directly.
#
# So the default is now the probe tree, which is the safe direction: a run whose
# destination nobody chose is a run nobody promised was measured. The measurement
# machine names its own destination, as the runbook shows, and is unaffected.
if [ -n "${IUOO_RESULTS_DIR:-}" ]; then
  OUT="${IUOO_RESULTS_DIR}"
elif [ "${IUOO_DEDICATED_MACHINE:-}" = "1" ]; then
  echo "REFUSED: this run declares a measurement machine (IUOO_DEDICATED_MACHINE=1)" >&2
  echo "         but names no destination, so it would fall back to the probe tree" >&2
  echo "         and its timings would read as a probe. Set IUOO_RESULTS_DIR to the" >&2
  echo "         directory this session should write, then run again." >&2
  exit 12
else
  OUT="${ROOT}/results-probe"
  # Not for `run.sh build`, which writes no results at all. Printing a
  # destination there says the build is about to measure something.
  if [ "${1:-}" != "build" ]; then
    echo "note: no IUOO_RESULTS_DIR set, so this run writes to ${OUT}" >&2
    echo "      (timings from there are probes, not measurements)" >&2
  fi
fi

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
regime-probe           RunProbes                which regime makes the gap large
adaptive-selector      RunAdaptiveSelector      adaptive selector, three exact routes
external-baseline      RunExternalBaseline      comparison against an external baseline (TKUS)
dataset-profile        RunDatasetTable          size, alphabet, quantity spread, roughness
traversal-baseline     RunTraversalBaseline     queue-traversal baseline: time and memory vs k, span, size
ranking-export         RunRankingExport         full-model versus quantities-one ranking, with tie counts
selector-ladder        RunSelectorLadder        queue traversal, greedy and exact interval selectors against the window DP
window-states          RunWindowStates          live and allocated window-DP states over span and pattern length
certified-ranking      RunCertifiedRanking      end-to-end weighted top-k from external-only candidates, with and without the certificate
"

class_for () {
  echo "${EXPERIMENTS}" | awk -v want="$1" '$1 == want { print $2 }'
}

usage () {
  echo "usage: bash run.sh <experiment> <dataset> [flags...]"
  echo "       bash run.sh build [mvn arguments...]"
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

if command -v shasum >/dev/null; then SHA="shasum -a 256"
elif command -v sha256sum >/dev/null; then SHA="sha256sum"
else echo "neither shasum nor sha256sum found on PATH" >&2; exit 1; fi

[ $# -ge 1 ] || { usage; exit 2; }

# Building goes through here so that the source check runs before javac does,
# rather than beside it. A check that runs after the build, or in the same
# command as the build, is a log line and not a gate. Typing `mvn` directly
# still bypasses it, which is why the refusals below name this command.
if [ "$1" = "build" ]; then
  shift
  . "${ROOT}/tools/source_gate.sh"
  # Both trees: the working tree because that is what javac compiles, and HEAD
  # because a violation already committed is on its way out whether or not the
  # copy on disk has been fixed. Committing the fix is the way past that.
  refuse_unless_source_is_english "${ROOT}" 4 5 "it was not built" "worktree HEAD"
  cd "${ROOT}/core"
  # Extra arguments go before the goal, so that `run.sh build clean` becomes
  # `mvn clean package` rather than a package followed by a clean.
  exec mvn -q ${1+"$@"} package
fi

EXPERIMENT="$1"; shift
CLASS="$(class_for "${EXPERIMENT}")"
[ -n "${CLASS}" ] || { echo "unknown experiment: ${EXPERIMENT}" >&2; echo >&2; usage >&2; exit 2; }
[ -d "${CLASSES}" ] || { echo "not built yet. Run:  bash run.sh build" >&2; exit 3; }

# Two experiments generate their own inputs and take no dataset.
if [ "${EXPERIMENT}" = "correctness" ] || [ "${EXPERIMENT}" = "worst-case" ]; then
  exec java -Xmx8g -cp "${CLASSES}" "iuauoosp.cli.${CLASS}" --out "${OUT}" "$@"
fi

[ $# -ge 1 ] || { echo "missing dataset name" >&2; echo >&2; usage >&2; exit 2; }
DATASET="$1"; shift

SEQ=""
for candidate in "${DATA}/${DATASET}.seq" "${DATA}"/*/"${DATASET}.seq"; do
  if [ -f "${candidate}" ]; then SEQ="${candidate}"; break; fi
done
[ -n "${SEQ}" ] || { echo "dataset not found: ${DATASET}" >&2; echo >&2; usage >&2; exit 1; }

# Identity of the run, recorded in run_meta.json so that a number found later can
# be traced back. The dataset hash matters because a rebuilt file under the same
# name is different data and the name hides that; the code hash is what separates
# "this number is stale" from "the code has changed since".
# Hash the CONTENT, not the lines a checksum tool prints. Both shasum and
# sha256sum print "<digest>  <path>", so feeding those lines back into the tool
# folds the path into the digest: the same file under a different path, or on a
# different machine, produced a different dataset_sha256. That defeats the one
# question this field exists to answer -- is this the same data as last time --
# and it did: two runs of the same code on rebuilt data could not be told apart
# from two runs on identical data, and the rebuild was found by comparing
# measured quantities instead. Reading from stdin makes the tool print "-" in
# place of the path, so only bytes reach the digest.
#
# The prefix marks the scheme. "c1:" (above, until 2026-11-28) still depended on
# the operating system: the raw bytes included CRLF on the Windows machine, and
# the hashed lines included Git Bash's " *-" marker. "c2:" removes carriage
# returns and hashes only the hex digests, so one dataset has one identity on
# every machine. The scheme and its reasons live in tools/dataset_digest.sh.
. "${ROOT}/tools/dataset_digest.sh"
DATA_SHA="$(dataset_digest "${SEQ}" "${SEQ%.seq}.util")" \
  || { echo "could not compute the dataset identity; nothing was run" >&2; exit 1; }
# The c1 value this machine would have recorded, kept only so the duplicate-run
# guard below still recognises runs written under c1. It is never recorded.
DATA_SHA_C1="c1:$( { $SHA < "${SEQ}"; $SHA < "${SEQ%.seq}.util"; } | $SHA | cut -c1-16 )"
CODE_SHA="$(find "${CLASSES}" -name '*.class' -type f -exec $SHA {} \; 2>/dev/null \
            | awk '{print $1}' | sort | $SHA | cut -c1-16)"
CMDLINE="${EXPERIMENT} ${DATASET}${*:+ $*}"
RUN_KEY="$(printf '%s|%s|%s' "${CMDLINE}" "${DATA_SHA}" "${CODE_SHA}" | $SHA | cut -c1-16)"
RUN_KEY_C1="$(printf '%s|%s|%s' "${CMDLINE}" "${DATA_SHA_C1}" "${CODE_SHA}" | $SHA | cut -c1-16)"

# Refuse a run that has already been done: same experiment, same flags, same data,
# same code. Repeating it only produces a second number for a question already
# answered. Pass --force when the repetition is the point, as in a stability check.
if [ "${IUOO_FORCE:-}" != "1" ]; then
  # Only a run that produced results counts as done. A run killed part way
  # through leaves run_meta.json behind, because that is written before the work
  # starts, and matching on it alone would lock out the retry -- which is the
  # failure this guard exists to avoid, arriving from the other direction.
  prior=""
  # Either key: a run written before c2 carries the key built from its c1 value.
  for candidate in $(grep -lsE "\"run_key\": \"(${RUN_KEY}|${RUN_KEY_C1})\"" "${OUT}"/*/run_meta.json 2>/dev/null); do
    results="$(dirname "${candidate}")/raw_results.csv"
    if [ -s "${results}" ]; then prior="${candidate}"; break; fi
  done
  if [ -n "${prior}" ]; then
    echo "This run already exists: $(dirname "${prior}")" >&2
    echo "  run_key: ${RUN_KEY}" >&2
    echo "  command: ${CMDLINE}" >&2
    echo "Set IUOO_FORCE=1 to run it again." >&2
    exit 6
  fi
fi

exec java -Xmx8g \
  -Diuoo.run_key="${RUN_KEY}" \
  -Diuoo.dataset_sha256="${DATA_SHA}" \
  -Diuoo.code_sha256="${CODE_SHA}" \
  -Diuoo.cmdline="${CMDLINE// /_}" \
  -Diuoo.source_check="${SOURCE_CHECK_STATE:-not recorded (gate not sourced by this caller)}" \
  -cp "${CLASSES}" "iuauoosp.cli.${CLASS}" \
  --sequences "${SEQ}" --utilities "${SEQ%.seq}.util" \
  --dataset "${DATASET}" --out "${OUT}" "$@"
