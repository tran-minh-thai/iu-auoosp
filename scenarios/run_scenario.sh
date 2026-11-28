#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Runs one scenario. Invoke through the interpreter (bash run_scenario.sh ...)
# rather than as ./run_scenario.sh: the executable bit does not survive zip
# archives or synced drives, and a permission error on someone else's machine is
# not a useful failure mode.
set -euo pipefail

SCENARIO="${1:?usage: bash run_scenario.sh SC2 <dataset-name> [extra --flags]}"
DATASET="${2:?usage: bash run_scenario.sh SC2 <dataset-name> [extra --flags]}"
shift 2

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLASSES="${ROOT}/core/target/classes"
DATA_DIR="${IUOO_DATA_DIR:-${ROOT}/data}"
# The repository lives on a Google Drive mount, which sometimes accepts a write
# and then reads the file back as zero bytes. ResultWriter catches that and tells
# the caller to write to local disk and copy the result in — but until now there
# was no way to do so, which made the remedy unusable. IUOO_RESULTS_DIR is that
# way: point it at local disk, and the run directory is copied back afterwards
# with its size verified.
RESULTS_DIR="${IUOO_RESULTS_DIR:-${ROOT}/results}"
FINAL_RESULTS_DIR="${ROOT}/results"

# Guard on what is actually run. It used to test for the jar while the run used
# target/classes, so a plain `mvn compile` was refused even though everything
# needed was present — the kind of mismatch that only shows up on someone else's
# machine.
if [[ ! -d "${CLASSES}" ]]; then
  echo "Build first:  (cd ${ROOT}/core && mvn -q compile)" >&2
  exit 1
fi

# Resolve the scenario BEFORE looking for the dataset. Both were being
# checked in the opposite order, so mistyping the scenario name reported a
# missing dataset — the wrong error, pointing at the wrong argument.
# Which class implements this scenario is read from scenarios.yaml, not kept in a
# second table here. A duplicate table drifts, and the drift shows up as a run
# whose artifact carries one scenario name and another scenario's numbers.
#
# The lookup is deliberately blunt — find the `SCn:` line, take the first
# `runner:` after it. That is enough for this file's shape and needs no YAML
# parser; if the file ever gains nesting that breaks it, the guard below fails
# loudly rather than picking the wrong class.
REGISTRY="${ROOT}/scenarios/scenarios.yaml"
[[ -f "${REGISTRY}" ]] || { echo "No such registry: ${REGISTRY}" >&2; exit 1; }

MAIN="$(awk -v want="  ${SCENARIO}:" '
  $0 == want { found = 1; next }
  found && /^  SC[0-9]+:/ { exit }
  found && $1 == "runner:" { print $2; exit }
' "${REGISTRY}")"

# A number can be IN the registry and still not be a scenario: SC18..SC33 were
# handed out to measurement ROUNDS of an existing scenario. Saying "not in the
# registry" for those would be false, and false in exactly the way that made the
# numbering confusing in the first place. Name the parent instead.
ROUND_OF="$(awk -v want="  ${SCENARIO}:" '
  $0 == want { found = 1; next }
  found && /^  SC[0-9]+:/ { exit }
  found && $1 == "round_of:" { print $2; exit }
' "${REGISTRY}")"

if [[ -n "${ROUND_OF}" ]]; then
  echo "'${SCENARIO}' is not a scenario: it is a MEASURING ROUND of ${ROUND_OF}." >&2
  echo "Run:  bash scenarios/run_scenario.sh ${ROUND_OF} <DATASET>" >&2
  echo "Numbering map: paper/DANH_SO.md" >&2
  exit 4
fi

# Third way a number can fail to run, and the one that was reported dishonestly:
# SC1..SC13 are DECLARED in the registry (title, question, datasets, outputs) but
# no `runner:` was ever written for them. Saying "not in the registry" sent the
# reader to look for something that is already there.
if grep -q "^  ${SCENARIO}:$" "${REGISTRY}" && [[ -z "${MAIN}" ]]; then
  echo "Scenario '${SCENARIO}' is in the registry but has no runner yet." >&2
  echo "It is a design, not an implementation: see its 'question:' and 'outputs:' fields." >&2
  # The list of runnable scenarios is NOT written out here any more. The old
  # copy named a fixed range and went stale twice: it missed the scenarios added
  # after it was written, and then three more moved to `runner: none` when their
  # classes left the repository. A hand-copied finite list goes stale at exactly
  # the next addition -- ask the registry, which is the only place that knows.
  echo "Runnable scenarios: entries whose 'runner:' is not 'none' in ${REGISTRY}" >&2
  echo "Check every 'runner:' still resolves: python3 tools/check_runner_classes.py" >&2
  exit 5
fi

if [[ -z "${MAIN}" ]]; then
  echo "Scenario '${SCENARIO}' is not in ${REGISTRY}." >&2
  echo "Add it there with a 'runner:' field, or invoke the class directly." >&2
  echo "Refusing a default: the default runner is the TIMING runner, and it would" >&2
  echo "label '${SCENARIO}' onto a result that is not that scenario's." >&2
  exit 2
fi

if [[ "${MAIN}" == "none" ]]; then
  WHERE="$(awk -v want="  ${SCENARIO}:" '
    $0 == want { found = 1; next }
    found && /^  SC[0-9]+:/ { exit }
    found && $1 == "where:" { $1 = ""; sub(/^ /, ""); print; exit }
  ' "${REGISTRY}")"
  echo "Scenario '${SCENARIO}' has no Java runner." >&2
  echo "It lives at: ${WHERE:-see scenarios.yaml}" >&2
  exit 3
fi


# Datasets live in subdirectories of data/ (nettree, maue, tierB, tierD, ...).
# Search them instead of making every caller know which one, and instead of
# making them export IUOO_DATA_DIR by hand — a step that is easy to forget and
# whose failure looks like a missing dataset rather than a wrong directory.
# IUOO_DATA_DIR still wins when set, for a data tree kept outside the repo.
SEQ=""
if [[ -n "${IUOO_DATA_DIR:-}" ]]; then
  SEQ="${IUOO_DATA_DIR}/${DATASET}.seq"
else
  for candidate in "${ROOT}/data/${DATASET}.seq" "${ROOT}"/data/*/"${DATASET}.seq"; do
    if [[ -f "${candidate}" ]]; then SEQ="${candidate}"; break; fi
  done
fi
UTIL="${SEQ%.seq}.util"

if [[ -z "${SEQ}" || ! -f "${SEQ}" || ! -f "${UTIL}" ]]; then
  echo "Dataset '${DATASET}' not found (both .seq and .util are required)." >&2
  echo "Searched: ${IUOO_DATA_DIR:-${ROOT}/data and its subdirectories}" >&2
  echo "Available datasets:" >&2
  find "${ROOT}/data" -name '*.seq' -exec basename {} .seq \; 2>/dev/null \
    | sort | head -20 | sed 's/^/  /' >&2
  exit 1
fi

# ---------------------------------------------------------------------------
# Duplicate-run guard.
#
# A run is identified by what can change its numbers: the scenario, the command
# line, the BYTES of the dataset and the BYTES of the compiled code. Timestamps
# and machine facts are recorded too, but they do not distinguish two runs
# asking the same question — and asking the same question twice is the waste
# this guard exists to prevent. Note what is deliberately NOT in the key:
# nothing about the machine. The same question on a second machine is a
# replication, and replications must be allowed to run.
#
# The key is written into run_meta.json, so the next invocation can find the
# earlier answer instead of recomputing it.
# ---------------------------------------------------------------------------
FORCE=0
FILTERED=""
for arg in "$@"; do
  if [[ "${arg}" == "--force" ]]; then FORCE=1; else FILTERED="${FILTERED} ${arg}"; fi
done
if [[ "${FORCE}" -eq 1 ]]; then set -- ${FILTERED}; fi

sha() { shasum -a 256 "$@" 2>/dev/null | awk '{print $1}'; }

# Dataset identity by content, not by name: a rebuilt `data/` under the same
# filename is a different dataset, and the name would hide that. The "c2:"
# scheme, shared with run.sh, gives the same value on Windows and macOS; see
# tools/dataset_digest.sh. Until 2026-11-28 this line wrote a bare hex value of
# the raw bytes, which differed on the Windows machine because its datasets
# carry CRLF; and its `|| true` would have recorded an empty identity on failure.
. "${ROOT}/tools/dataset_digest.sh"
DATA_SHA="$(dataset_digest "${SEQ}" "${UTIL}")" \
  || { echo "could not compute the dataset identity; nothing was run" >&2; exit 1; }
# The value the old line would have recorded, kept only so the duplicate-run
# guard below still recognises runs written before c2. It is never recorded.
DATA_SHA_OLD="$( { sha "${SEQ}"; sha "${UTIL}"; } | sha | cut -c1-16 || true)"
# Code identity by the bytes of every class file. `git_commit` cannot serve
# here — this tree is not under version control, so it records "unknown".
CODE_SHA="$(find "${CLASSES}" -name '*.class' -type f -exec shasum -a 256 {} \; 2>/dev/null \
            | awk '{print $1}' | sort | sha | cut -c1-16 || true)"
CMDLINE="${SCENARIO} ${DATASET}${*:+ $*}"
RUN_KEY="$(printf '%s|%s|%s' "${CMDLINE}" "${DATA_SHA}" "${CODE_SHA}" | sha | cut -c1-16)"
RUN_KEY_OLD="$(printf '%s|%s|%s' "${CMDLINE}" "${DATA_SHA_OLD}" "${CODE_SHA}" | sha | cut -c1-16)"

# `|| true` is load-bearing: grep exits 1 when nothing matches, and under
# `set -e -o pipefail` that killed the script silently — no output, no run, no
# error. A guard that fails closed and says nothing is worse than no guard.
# Either key: a run written before c2 carries the key built from the old value.
PRIOR="$(grep -lsE "\"run_key\": \"(${RUN_KEY}|${RUN_KEY_OLD})\"" "${RESULTS_DIR}"/*/run_meta.json 2>/dev/null | head -1 || true)"
if [[ -n "${PRIOR}" && "${FORCE}" -eq 0 ]]; then
  echo "This run already exists -- same scenario, flags, data and code." >&2
  echo "  ran at : $(dirname "${PRIOR}")" >&2
  echo "  run_key: ${RUN_KEY}" >&2
  echo "  command: ${CMDLINE}" >&2
  echo "" >&2
  echo "Repeating it only produces a second number for one question. If that is" >&2
  echo "the point (a repeat measurement, a stability check), pass --force." >&2
  exit 6
fi

# Heap size is a declared protocol row, so it is set here rather than left to
# whatever the machine defaults to.
JVM_OPTS="${IUOO_JVM_OPTS:--Xmx8g -Xms8g -XX:+UseG1GC}"
JVM_OPTS="${JVM_OPTS} -Diuoo.run_key=${RUN_KEY} -Diuoo.dataset_sha256=${DATA_SHA}"
# Spaces become underscores: JVM_OPTS is expanded unquoted (it must be, to split
# into separate -X flags), so a space inside a -D value would split the property
# and silently truncate the recorded command line.
JVM_OPTS="${JVM_OPTS} -Diuoo.code_sha256=${CODE_SHA} -Diuoo.cmdline=${CMDLINE// /_}"

# RunScenario is the only main class that reads --scenario; the dedicated runners
# stamp their own scenario id, so passing it would be a duplicate argument.
# Built as a plain string, not an array: macOS still ships bash 3.2, where
# expanding an empty array under `set -u` is an unbound-variable error.
SCENARIO_ARG=""
if [[ "${MAIN}" == "iuauoosp.cli.RunScenario" ]]; then
  SCENARIO_ARG="--scenario ${SCENARIO}"
fi

# shellcheck disable=SC2086
java ${JVM_OPTS} -cp "${CLASSES}" "${MAIN}" \
  ${SCENARIO_ARG} \
  --dataset "${DATASET}" \
  --sequences "${SEQ}" \
  --utilities "${UTIL}" \
  --out "${RESULTS_DIR}" \
  "$@"

# Copy back and verify. A copy that lands as zero bytes is reported, not ignored:
# the whole point of staging on local disk is that the failure becomes visible.
if [[ "${RESULTS_DIR}" != "${FINAL_RESULTS_DIR}" ]]; then
  for staged in "${RESULTS_DIR}"/${SCENARIO}_*; do
    [[ -d "${staged}" ]] || continue
    name="$(basename "${staged}")"
    cp -R "${staged}" "${FINAL_RESULTS_DIR}/" || continue
    for src in "${staged}"/*.csv; do
      [[ -f "${src}" ]] || continue
      dst="${FINAL_RESULTS_DIR}/${name}/$(basename "${src}")"
      a=$(wc -c < "${src}" | tr -d " ")
      b=$(wc -c < "${dst}" 2>/dev/null | tr -d " ")
      if [[ "${a}" != "${b}" ]]; then
        echo "COPY FAILED: ${dst} is ${b:-0} bytes, the original is ${a} bytes." >&2
        echo "The staged copy is intact at ${src} -- do not quote the copied one." >&2
        exit 7
      fi
    done
    echo "copied to ${FINAL_RESULTS_DIR}/${name} (size verified)"
  done
fi
