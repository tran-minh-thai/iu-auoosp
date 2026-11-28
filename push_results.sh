#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Publish a finished results directory to main.
#
#   bash push_results.sh /c/iuno-results
#
# Everything lives on one branch on purpose. Results on a side branch have to be
# checked out separately to be read, and the first thing anyone does with them is
# compare against results from another run -- which a second branch makes harder,
# not easier. They go under iuno-results/ here, while results/ stays ignored as
# the scratch directory the runner writes into.
#
# Each publish is its own commit and its own directory,
# iuno-results/<UTC time>-<short commit>, so which code produced which numbers
# stays readable both in the history and in the tree. Nothing already published
# is ever overwritten.
#
# It refuses in eight cases, each with its own exit code: no such directory (1),
# the directory holds no run (2), the metadata check fails (3), files are staged
# outside the results (4), the source check fails (5), a required check cannot
# run because there is no python3 (6), HEAD still contains commits the
# 2026-09-25 history rewrite removed (7), or a run in the directory is already
# published under iuno-results/ (8). "Not publishable" and "not checked" are
# separate codes because they call for different actions.
#
# Written for bash 3.2 so that it works on a stock macOS shell.
set -euo pipefail

RESULTS="${1:?usage: bash push_results.sh <results-directory>}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

[ -d "${RESULTS}" ] || { echo "No such directory: ${RESULTS}" >&2; exit 1; }

# A suite that failed leaves an empty tree, and an empty tree published under a
# confident commit message is worse than no commit at all.
count=$(find "${RESULTS}" -name run_meta.json | wc -l | tr -d ' ')
[ "${count}" -gt 0 ] || {
  echo "REFUSED: ${RESULTS} holds no run_meta.json, so it holds no run." >&2
  exit 2; }

cd "${ROOT}"

# First, because every later step builds on HEAD and the push at the end sends
# all of it. A checkout made before the history rewrite, merged by hand with the
# new main, would push the removed commits back as a fast-forward.
. "${ROOT}/tools/history_gate.sh"
refuse_if_history_was_rewritten "${ROOT}" 7

# The source is checked here because this script is the only thing in the
# repository that publishes to GitHub, and `git push origin HEAD` at the end
# publishes the whole branch -- every source commit sitting unpushed rides along
# with the results. So this is the last point at which source that must not be
# published can still be stopped.
#
# HEAD and not the working tree, because HEAD is what the push sends. Checking
# the disk here would refuse over an uncommitted edit that nobody is publishing,
# and pass over a violation sitting in the commit that is about to go out. The
# dirty-tree warning below covers the other half: that the code on disk is not
# the code being named.
. "${ROOT}/tools/source_gate.sh"
refuse_unless_source_is_english "${ROOT}" 5 6 "nothing was published" "HEAD"

# Check the metadata before publishing rather than after. A check that runs after
# the push is a log line, not a gate.
#
# A missing interpreter is a refusal and not a skip. This used to be wrapped in
# `if command -v python3`, so on a machine without Python the publish went ahead
# with the metadata unchecked and said nothing about it -- which reads afterwards
# exactly like a publish that passed.
command -v python3 >/dev/null || {
  echo "REFUSED: no python3 on PATH, so the metadata cannot be checked." >&2
  echo "Install Python 3.10 or newer before publishing." >&2; exit 6; }
python3 tools/check_artifact_metadata.py "${RESULTS}" || {
  echo "REFUSED: metadata check failed; fix it before publishing." >&2; exit 3; }

# A run is a directory holding run_meta.json, and its directory name is unique to
# it. Repeating a finished measurement command does not measure again -- run.sh
# refuses a run it has already done -- so the results directory still holds the
# old runs, the wrapper's check passes on them, and without this step they would
# be copied in a second time under a new name. Checked before anything is copied.
already=""
while IFS= read -r meta; do
  name="$(basename "$(dirname "${meta}")")"
  for published in iuno-results/*/"${name}"/run_meta.json; do
    [ -e "${published}" ] && already="${already}  ${name}  ->  $(dirname "${published}")
"
  done
done <<EOF_RUNS
$(find "${RESULTS}" -name run_meta.json)
EOF_RUNS
if [ -n "${already}" ]; then
  echo "REFUSED: runs in ${RESULTS} are already published, so this would publish" >&2
  echo "them a second time:" >&2
  printf '%s' "${already}" >&2
  echo "Nothing was copied. A new measurement writes new run directories; publish those." >&2
  exit 8
fi

COMMIT="$(git rev-parse HEAD)"
TREE="clean"
if [ -n "$(git status --porcelain -- ':!iuno-results')" ]; then
  TREE="MODIFIED"
  echo "WARNING: the working tree is dirty outside iuno-results/. The commit" >&2
  echo "will name ${COMMIT}, which is then not exactly the code that ran." >&2
fi

STAMP="$(date -u +%Y%m%d-%H%M%S)"
DEST="iuno-results/${STAMP}-${COMMIT:0:7}"
mkdir -p "${DEST}"
cp -R "${RESULTS}/." "${DEST}/"

# Refuse if anything unrelated is already staged. `git commit` without a pathspec
# commits the whole index, not the paths just added, so whatever the operator
# left staged rides along under a commit message about results. That is not
# hypothetical: a 9 MB Maven installer reached this repository that way, in a
# commit titled "Results ...".
staged_elsewhere="$(git diff --cached --name-only -- . ":(exclude)${DEST}")"
if [ -n "${staged_elsewhere}" ]; then
  echo "REFUSED: files are staged outside ${DEST} and would be published with the" >&2
  echo "results under a commit message about results:" >&2
  echo "${staged_elsewhere}" | sed 's/^/  /' >&2
  echo "Unstage them (git restore --staged <path>) and run this again." >&2
  exit 4
fi

git add "${DEST}"
# The pathspec matters as much as the add: without it this commits the index.
git commit -q -m "Results ${STAMP} from ${RESULTS}

Produced by run_all_experiments.sh on the dedicated machine, at code ${COMMIT}
with a ${TREE} working tree. Environment, per-run exit codes and raw output are
in the tree. ${count} runs." -- "${DEST}"
git push origin HEAD

echo
echo "Published ${count} runs to ${DEST} on $(git rev-parse --abbrev-ref HEAD)."
