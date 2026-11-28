#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Point this clone's hooks at tools/hooks, and prove the result fires.
#
#   bash tools/install_hooks.sh
#
# Hooks live under .git/, which is not part of what a clone carries, so a hook
# committed to the repository does nothing until someone runs this. That is a
# fact about git and not something this repository can arrange away: the hook is
# a convenience for whoever installs it, and the gates in run.sh,
# run_all_experiments.sh and push_results.sh are what actually hold.
#
# Written for bash 3.2 so that it works on a stock macOS shell.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${ROOT}"

git config core.hooksPath tools/hooks
chmod +x tools/hooks/pre-commit

echo "core.hooksPath = $(git config core.hooksPath)"

# Installing is not the same as working. An unreadable hook, a hooksPath that
# does not resolve, or a shell that cannot run the file would all leave the
# line above looking exactly like success, so the hook is run once here against
# the current index and its verdict reported.
echo
echo "Running the hook once against the current index:"
if bash tools/hooks/pre-commit; then
  echo
  echo "The hook ran and passed. Commits are now checked before they are made."
  echo "Bypass a single commit with:  git commit --no-verify"
else
  status=$?
  echo
  echo "The hook ran and REFUSED the current index (exit ${status})."
  echo "That is the hook working. Fix the source, or commit with --no-verify."
  exit "${status}"
fi
