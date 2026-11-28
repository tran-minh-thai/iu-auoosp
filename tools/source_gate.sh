# SPDX-License-Identifier: MIT
# The source check as a gate, shared by run.sh, run_all_experiments.sh and
# push_results.sh.
#
# It lives in one file because it is one rule. Two copies of a refusal drift,
# and the copy that drifts is the one nobody reads until it lets something
# through.
#
#   . "${ROOT}/tools/source_gate.sh"
#   refuse_unless_source_is_english "${ROOT}" <failed-code> <cannot-check-code> \
#       "<what does not happen>" ["worktree" | "index" | <commit> | a list]
#
# The last argument says which trees to read, and every one named must pass.
# The build and the suite read "worktree HEAD": the working tree because that is
# what gets compiled and run, and HEAD because that is what a later publish
# sends and what every artifact names. Publishing reads HEAD alone, since what
# is on disk is not what the push carries. The pre-commit hook reads the index
# alone, since that is what the commit records -- and pointedly not HEAD, which
# would refuse the commit that fixes HEAD. The default, if nothing is named, is
# the working tree.
#
# The consequence of reading both: a violation already committed refuses a build
# even after it has been fixed on disk. That is deliberate. Committing the fix
# is the way past it, and IUOO_SKIP_SOURCE_CHECK=1 is there for the case where
# it is not.
#
# The two exit codes are separate on purpose. "The source is not publishable"
# and "the source could not be checked" call for different actions, and a
# caller that cannot tell them apart will treat the second as the first.
#
# The function exits the calling script on refusal, and sets SOURCE_CHECK_STATE
# to what was checked or to SKIPPED, so that a caller writing an environment
# file can record which it was. A skipped check that leaves no trace in the
# record is worse than no check: the record then reads as though it ran.
#
# Written for bash 3.2 so that it works on a stock macOS shell.

# Exported so it crosses into the runners this script's caller spawns. Without
# that it lives and dies in one shell, and the artifacts say nothing about
# whether the gate ran -- which is how an override that disabled the gate
# entirely went unrecorded in 1513 artifacts.
SOURCE_CHECK_STATE="unknown"
export SOURCE_CHECK_STATE

refuse_unless_source_is_english () {
  gate_root="$1"
  gate_failed_code="$2"
  gate_unavailable_code="$3"
  gate_consequence="$4"
  gate_trees="${5:-worktree}"

  if [ "${IUOO_SKIP_SOURCE_CHECK:-}" = "1" ]; then
    echo "NOTE: IUOO_SKIP_SOURCE_CHECK=1, so the source is NOT checked." >&2
    SOURCE_CHECK_STATE="SKIPPED (IUOO_SKIP_SOURCE_CHECK=1)"
  export SOURCE_CHECK_STATE
    return 0
  fi

  # Refusing is the point. Skipping quietly because the interpreter is absent
  # would leave something that looks checked and is not.
  #
  # "python3" first, then "python": on the Windows machine that runs the suite,
  # Git Bash has "python" and frequently has no "python3" at all, so insisting
  # on the name would refuse the suite on a machine that has Python. The
  # fallback is version-checked rather than trusted by name, since "python" is
  # Python 2 on some systems and the checker needs 3.
  GATE_PYTHON=""
  if command -v python3 >/dev/null; then
    GATE_PYTHON="python3"
  elif command -v python >/dev/null && python -c 'import sys; sys.exit(0 if sys.version_info[0] >= 3 else 1)' 2>/dev/null; then
    GATE_PYTHON="python"
  fi
  if [ -z "${GATE_PYTHON}" ]; then
    echo "REFUSED: no Python 3 on PATH, so the source cannot be checked." >&2
    echo "Looked for python3, then python. Install Python 3.10 or newer, or" >&2
    echo "set IUOO_SKIP_SOURCE_CHECK=1 to proceed without the check." >&2
    exit "${gate_unavailable_code}"
  fi

  gate_checked=""
  for gate_tree in ${gate_trees}; do
    if [ "${gate_tree}" = "worktree" ]; then
      "${GATE_PYTHON}" "${gate_root}/tools/check_source_english.py" || {
        echo >&2
        echo "REFUSED: the source is not publishable, so ${gate_consequence}." >&2
        exit "${gate_failed_code}"; }
      gate_checked="${gate_checked}${gate_checked:+, }working tree"
      continue
    fi

    if [ "${gate_tree}" = "index" ]; then
      "${GATE_PYTHON}" "${gate_root}/tools/check_source_english.py" --staged || {
        echo >&2
        echo "REFUSED: the source is not publishable, so ${gate_consequence}." >&2
        exit "${gate_failed_code}"; }
      gate_checked="${gate_checked}${gate_checked:+, }index"
      continue
    fi

    # A named commit that does not exist is "cannot check", not "not
    # publishable". A repository with no commit yet reaches this, and reporting
    # it as a violation would send the reader looking for one.
    git -C "${gate_root}" rev-parse --verify --quiet "${gate_tree}^{commit}" \
        >/dev/null || {
      echo "REFUSED: ${gate_tree} is not a commit here, so the source cannot" >&2
      echo "be checked against it." >&2
      exit "${gate_unavailable_code}"; }

    "${GATE_PYTHON}" "${gate_root}/tools/check_source_english.py" --rev "${gate_tree}" || {
      echo >&2
      echo "REFUSED: the source is not publishable, so ${gate_consequence}." >&2
      exit "${gate_failed_code}"; }
    gate_checked="${gate_checked}${gate_checked:+, }${gate_tree}"
  done

  # An empty tree list would otherwise pass silently, having checked nothing,
  # and the record would then claim a pass with no tree named in it.
  [ -n "${gate_checked}" ] || {
    echo "REFUSED: no tree was named to check, so nothing was checked." >&2
    exit "${gate_unavailable_code}"; }

  SOURCE_CHECK_STATE="passed (${gate_checked})"
  export SOURCE_CHECK_STATE
}
