#!/usr/bin/env bash
# Run the whole timing suite on a machine dedicated to it.
#
# Timing figures produced while anything else runs are not measurements, so this
# refuses to start unless you say the machine is free. Everything it needs to
# reproduce a number later -- machine, JVM, memory settings, load at the start,
# exit code of every run -- is written down as it goes, because a figure copied
# out of a terminal has lost the part that made it worth having.
#
#   IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_DEDICATED_MACHINE=1 \
#       bash run_all_experiments.sh
#
# IUOO_DATABASES and IUOO_EXPERIMENTS narrow the suite to a subset, which is
# useful for a dry run before committing the machine for the full sweep.
#
# Written for bash 3.2 so that it works on a stock macOS shell.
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
cd "${ROOT}"

# One database per distinct source with a measured quantity, so the table covers
# the range of regimes instead of repeating one. ONLINE_RETAIL_II_QTY is the only
# retail database here whose quantities are measured rather than generated; the
# rest of the shared release carries generated ones and is kept for the mechanism.
# Plain "-" and not ":-" on purpose: an empty value has to mean "none", not
# "fall back to the default". Running only the external baseline needs an empty
# database list, and with ":-" that silently ran the full five instead.
DATABASES="${IUOO_DATABASES-ONLINE_RETAIL_II_QTY ONLINE_RETAIL_II_ALL SIGN BMS1 FIFA}"
EXPERIMENTS="${IUOO_EXPERIMENTS-non-overlap-baselines degeneracy support-ranking bound-tightness ablation scalability}"
REPETITIONS="${IUOO_REPETITIONS:-5}"

# Ablation arms, when the full set is not wanted. On a large alphabet the
# patternjoin and reachable-extensions arms have run for over four hours without
# finishing, which stalls the whole suite behind them; narrowing the list is how
# that was worked around by hand last time. Doing it here instead means the
# choice is recorded: RunAblation writes arms_measured and arms_skipped into the
# run metadata, so a narrowed ablation cannot be mistaken for a complete one.
#
#   IUOO_ABLATION_ARMS="bound=none,index-intersection,posdict"
#
# Empty means every arm.
ABLATION_ARMS="${IUOO_ABLATION_ARMS:-}"

# Axes of the traversal-baseline scenario, when not all of them are wanted, passed
# on as --axes. The runner records the axes in its metadata, so a narrowed run
# cannot be mistaken for a complete one. Empty means the runner's default.
#
#   IUOO_TRAVERSAL_AXES="positions"
TRAVERSAL_AXES="${IUOO_TRAVERSAL_AXES:-}"

# The external baseline below runs at the end of every suite. A session that
# measures one scenario sets this to 1 so it does not publish a run nobody asked
# for; the skip is written into the run log like every other outcome.
SKIP_EXTERNAL="${IUOO_SKIP_EXTERNAL_BASELINE:-}"

RESULTS="${IUOO_RESULTS_DIR:-${ROOT}/results}"
SUITE="suite_$(date -u +%Y%m%d-%H%M%S)"
OUT="${RESULTS}/${SUITE}"

# What else the machine was doing when the suite started. This used to be a line
# for the operator to fill in by hand, because `uptime` prints nothing useful on
# Windows -- and the three suites run so far show why that does not work: two
# were left blank, and the automatic line above them printed the same frozen
# timestamp for every run, including one started a day later. An unanswered
# question is not evidence, so it is answered here instead.
load_snapshot () {
  if command -v uptime >/dev/null 2>&1 && uptime 2>/dev/null | grep -qi "load average"; then
    uptime
    ps -Ao pcpu,comm 2>/dev/null | sort -rn | head -6 || true
    return
  fi
  if command -v powershell >/dev/null 2>&1; then
    powershell -NoProfile -Command \
      "\$c=(Get-CimInstance Win32_Processor | Measure-Object -Property LoadPercentage -Average).Average; \
       Write-Output \"cpu load: \$c%\"; \
       Get-Process | Sort-Object CPU -Descending | Select-Object -First 5 Name,CPU | Format-Table -AutoSize | Out-String" \
      2>/dev/null && return
  fi
  if command -v wmic >/dev/null 2>&1; then
    wmic cpu get loadpercentage 2>/dev/null && return
  fi
  echo "no load snapshot available on this platform"
}

echo "=== Preflight ==="

if [ "${IUOO_DEDICATED_MACHINE:-}" != "1" ]; then
  cat >&2 <<'TEXT'
REFUSED: the machine has not been declared free.

A timing figure measured while something else is running is not a measurement,
and no check inside this script can tell the difference reliably. So it is
declared rather than detected:

    IUOO_DEDICATED_MACHINE=1 bash run_all_experiments.sh

Set it only when nothing else of consequence is running. The declaration is
recorded in the environment file alongside the results.
TEXT
  exit 10
fi

command -v java >/dev/null || { echo "REFUSED: no java on PATH" >&2; exit 11; }
JAVA_VERSION="$(java -version 2>&1 | head -1)"
JAVA_MAJOR="$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')"
[ "${JAVA_MAJOR}" -ge 17 ] || { echo "REFUSED: need JDK 17 or newer, found ${JAVA_VERSION}" >&2; exit 11; }

[ -d "${ROOT}/core/target/classes" ] || {
  echo "REFUSED: not built. Run:  bash run.sh build clean" >&2
  echo "which checks the source before it builds." >&2; exit 12; }

# The suite is gated on the source check as well as the build, because a built
# tree is not evidence that this tree was checked: `mvn` run by hand builds
# whatever is there, and the machine that runs the suite pulls the code rather
# than building it under this script's eye. Every artifact the suite writes
# names the commit it ran at, so a suite started from a tree that cannot be
# published stamps that commit onto results that outlive the mistake.
. "${ROOT}/tools/source_gate.sh"
# Both trees: the working tree is what the built classes came from, and HEAD is
# what every artifact this suite writes will name. A suite whose results cite a
# commit that cannot be published is the case worth refusing.
refuse_unless_source_is_english "${ROOT}" 15 16 "the suite did not start" \
    "worktree HEAD"

# A cloud-sync folder can accept a write and drop the content later, which shows
# up as an empty results file long after the run that produced it has finished.
# Detecting that by writing and reading back does not work -- the folder keeps
# small test files -- so the check is on the path, which is narrow but catches
# the case that has actually happened.
case "${RESULTS}" in
  *"My Drive"*|*"Google Drive"*|*CloudStorage*|*Dropbox*|*"iCloud Drive"*|*OneDrive*)
    cat >&2 <<TEXT
REFUSED: the results directory is inside a cloud-sync folder:
  ${RESULTS}

Write to local disk and copy afterwards:

    IUOO_RESULTS_DIR=/tmp/iuno-results IUOO_DEDICATED_MACHINE=1 bash run_all_experiments.sh

Set IUOO_SKIP_SYNC_CHECK=1 if you are certain this folder is safe.
TEXT
    [ "${IUOO_SKIP_SYNC_CHECK:-}" = "1" ] || exit 13;;
esac

for database in ${DATABASES}; do
  found=""
  for candidate in "${ROOT}/datasets/${database}.seq" "${ROOT}"/datasets/*/"${database}.seq"; do
    [ -f "${candidate}" ] && { found="${candidate}"; break; }
  done
  [ -n "${found}" ] || {
    echo "REFUSED: database not found: ${database}" >&2
    echo "Fetch the data first:  bash datasets/pull.sh" >&2
    exit 14; }
done

mkdir -p "${OUT}"

echo "=== Environment ==="
{
  echo "# Environment for ${SUITE}"
  echo
  echo "| item | value |"
  echo "|---|---|"
  echo "| machine | $(uname -m) · $( (sysctl -n machdep.cpu.brand_string 2>/dev/null \
      || grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2-) | sed 's/^ *//') |"
  echo "| cores | $( (sysctl -n hw.ncpu 2>/dev/null || nproc) ) |"
  echo "| memory | $( (sysctl -n hw.memsize 2>/dev/null | awk '{printf "%.0f GB", $1/1073741824}') \
      || free -h 2>/dev/null | awk 'NR==2{print $2}') |"
  echo "| operating system | $(uname -sr) |"
  echo "| JVM | ${JAVA_VERSION} |"
  echo "| heap | -Xmx8g, set by run.sh |"
  echo "| repetitions | ${REPETITIONS} |"
  echo "| results directory | ${RESULTS} |"
  echo "| started | $(date -u +%Y-%m-%dT%H:%M:%SZ) |"
  echo "| operator | ${USER:-unknown}@$(hostname) |"
  echo "| machine declared free | IUOO_DEDICATED_MACHINE=1 |"
  # Recorded rather than assumed: a skipped check that leaves no trace makes the
  # record read as though the check ran.
  echo "| source check | ${SOURCE_CHECK_STATE} |"
  echo
  echo "## Load at the start"
  echo '```'
  load_snapshot
  echo '```'
} > "${OUT}/environment.md"
cat "${OUT}/environment.md"

echo
echo "=== Running ==="
LOG="${OUT}/runs.tsv"
printf "experiment\tdatabase\texit_code\ttime\n" > "${LOG}"

record () {
  local experiment="$1" database="$2"; shift 2
  echo "--- ${experiment} / ${database} ---"
  local code=0
  # PIPESTATUS[0], not $?. After a pipeline $? is the exit of the LAST command,
  # which here is tee and is always zero -- so every failure run.sh reported was
  # swallowed. That is how a whole session once produced nothing and said nothing:
  # the experiment names had been passed comma-separated, run.sh refused the
  # unknown name with exit 2, and the suite recorded a 0 and carried on.
  IUOO_RESULTS_DIR="${RESULTS}" bash run.sh "${experiment}" "${database}" \
      --repetitions "${REPETITIONS}" "$@" 2>&1 | tee -a "${OUT}/output.log"
  code=${PIPESTATUS[0]}
  if [ "${code}" -ne 0 ]; then
    echo "--- ${experiment} / ${database} FAILED with exit ${code} ---" \
      | tee -a "${OUT}/output.log"
  fi
  printf "%s\t%s\t%s\t%s\n" "${experiment}" "${database}" "${code}" "$(date -u +%H:%M:%S)" >> "${LOG}"
}

# Refuse an unknown experiment name before running anything. Without this the
# suite walks the list, fails on each, and leaves a results tree that looks like a
# run nobody asked for. The names are whitespace-separated; a comma-separated list
# arrives here as one name that matches nothing, which is how a whole session once
# produced nothing and said nothing.
# `run.sh` with no arguments prints its usage and exits 2, which is correct of it.
# Under `set -o pipefail` that status propagates and `set -e` would kill this
# script without a word -- the same silent death this guard exists to prevent.
KNOWN="$(cd "${ROOT}" && { bash run.sh 2>&1 || true; } \
  | awk '/^datasets/ {f=0} f && NF {print $1} /^experiments:/ {f=1}')"
for experiment in ${EXPERIMENTS}; do
  if ! printf '%s\n' "${KNOWN}" | grep -qx -- "${experiment}"; then
    {
      echo "REFUSED: '${experiment}' is not an experiment."
      echo "IUOO_EXPERIMENTS is separated by SPACES, not commas."
      echo "Known names:"
      printf '%s\n' "${KNOWN}" | sed 's/^/  /'
    } >&2
    exit 2
  fi
done

for experiment in ${EXPERIMENTS}; do
  for database in ${DATABASES}; do
    if [ "${experiment}" = "ablation" ] && [ -n "${ABLATION_ARMS}" ]; then
      record "${experiment}" "${database}" --arms "${ABLATION_ARMS}"
    elif [ "${experiment}" = "traversal-baseline" ] && [ -n "${TRAVERSAL_AXES}" ]; then
      record "${experiment}" "${database}" --axes "${TRAVERSAL_AXES}"
    else
      record "${experiment}" "${database}"
    fi
  done
done

# The external baseline runs on the authors' own data, which is fetched rather
# than redistributed. Skipped with a message rather than failing the suite if it
# is not there, since the rest of the table does not depend on it.
if [ "${SKIP_EXTERNAL}" = "1" ]; then
  echo "--- external-baseline skipped: IUOO_SKIP_EXTERNAL_BASELINE=1 ---"
  printf "external-baseline\tSDB6\tskipped\t%s\n" "$(date -u +%H:%M:%S)" >> "${LOG}"
elif [ -f "${ROOT}/datasets/upstream/maue/SDB6.txt" ]; then
  # --baseline maue-java, explicitly. The runner defaults to TKUS, which has no
  # non-overlap constraint and whose class is not built here, so the default
  # produced a row saying the baseline did not run -- recorded honestly, and
  # useless. The maue-* flags below only mean something for the MAUE arm.
  record external-baseline SDB6 --baseline maue-java \
    --maue-sequences "${ROOT}/datasets/upstream/maue/SDB6.txt" \
    --maue-utilities "${ROOT}/datasets/upstream/maue/SDB6_NoExt.txt" \
    --min-eau 1500 --max-time-seconds 10800
else
  echo "--- external-baseline skipped: run  bash datasets/fetch_upstream.sh  first ---"
  printf "external-baseline\tSDB6\tskipped\t%s\n" "$(date -u +%H:%M:%S)" >> "${LOG}"
fi

failed=$(awk -F'\t' 'NR > 1 && $3 != "0" && $3 != "skipped"' "${LOG}" | wc -l | tr -d ' ')

echo
echo "=== Done ==="
echo "  environment : ${OUT}/environment.md"
echo "  run log     : ${LOG}"
echo "  full output : ${OUT}/output.log"
echo "  runs with a non-zero exit code: ${failed}"
echo
echo "Before quoting any number from this suite:"
echo "  1. Answer the load question at the end of environment.md."
echo "  2. Check the non-zero exit codes in the run log."
echo "  3. Every timing claim has to pass all four rules in the README:"
echo "     a SEPARATED verdict, five or more repetitions, arms compared inside one"
echo "     JVM, and one arm per JVM below roughly twenty percent."
