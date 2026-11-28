#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Pull whatever the dedicated machine has published, and read it.
#
#   bash scenarios/pull_and_analyze.sh
#
# Clones or updates a working copy outside this directory -- the project lives on
# a cloud-synced drive, and a git checkout there is a way to lose a file quietly.
# Then analyses every results tree that is newer than the last one analysed.
set -euo pipefail

REPO="${IUOO_REPO:-https://github.com/tran-minh-thai/iu-auoosp.git}"
WORK="${IUOO_PULL_DIR:-/tmp/iu-auoosp-pull}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [ -d "${WORK}/.git" ]; then
  git -C "${WORK}" fetch -q origin
  git -C "${WORK}" reset -q --hard origin/main
else
  git clone -q "${REPO}" "${WORK}"
fi

echo "Working copy : ${WORK}"
echo "At commit    : $(git -C "${WORK}" rev-parse --short HEAD)  $(git -C "${WORK}" log -1 --format=%cI)"

# Sorted by the commit that added each tree, not by name: the published trees are
# named by timestamp but an imported one is not, and sorting by name put a tree
# from the previous machine after every new one. The OLDEST commit touching the
# tree is the one that added it; this used to read the newest (log -1), so any
# later edit to an old tree moved it to the end and made it "latest". The same
# rule is implemented in tools/analyze_suite.py, which picks its default suite
# with it. `tail` and not `head`: head would close the pipe early, git would die
# of SIGPIPE under pipefail, and the fallback would stamp the tree 0.
trees=$(find "${WORK}/iuno-results" -mindepth 1 -maxdepth 1 -type d 2>/dev/null \
  | while read -r d; do
      printf "%s\t%s\n" \
        "$(git -C "${WORK}" log --format=%ct -- "$d" 2>/dev/null | tail -1 || echo 0)" "$d"
    done | sort -n | cut -f2-)
if [ -z "${trees}" ]; then
  echo "No results published yet." >&2
  exit 1
fi

echo
echo "Results trees on main:"
for t in ${trees}; do
  printf "  %-28s %s runs\n" "$(basename "$t")" \
      "$(find "$t" -name run_meta.json | wc -l | tr -d ' ')"
done

LATEST="$(echo "${trees}" | tail -1)"
TARGET="${1:-${LATEST}}"

echo
echo "Analysing: ${TARGET}"
python3 "${HERE}/tools/check_artifact_metadata.py" "${TARGET}" || true
python3 "${HERE}/tools/analyze_suite.py" "${TARGET}"
