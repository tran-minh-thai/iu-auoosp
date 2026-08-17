# The source check as a gate, shared by run.sh and run_all_experiments.sh.
#
# It lives in one file because it is one rule. Two copies of a refusal drift,
# and the copy that drifts is the one nobody reads until it lets something
# through.
#
#   . "${ROOT}/tools/source_gate.sh"
#   refuse_unless_source_is_english "${ROOT}" <failed-code> <cannot-check-code> \
#       "<what does not happen>" [commit]
#
# With no commit the working tree is checked, which is what a caller about to
# compile the working tree needs. Pass HEAD when the caller is about to publish
# a commit instead. Checking one while acting on the other means the check
# describes something other than what happens.
#
# The two exit codes are separate on purpose. "The source is not publishable"
# and "the source could not be checked" call for different actions, and a
# caller that cannot tell them apart will treat the second as the first.
#
# The function exits the calling script on refusal, and sets SOURCE_CHECK_STATE
# to "passed" or "SKIPPED" so that a caller writing an environment file can
# record which of the two it was. A skipped check that leaves no trace in the
# record is worse than no check: the record then reads as though it ran.
#
# Written for bash 3.2 so that it works on a stock macOS shell.

SOURCE_CHECK_STATE="unknown"

refuse_unless_source_is_english () {
  gate_root="$1"
  gate_failed_code="$2"
  gate_unavailable_code="$3"
  gate_consequence="$4"
  gate_rev="${5:-}"

  if [ "${IUOO_SKIP_SOURCE_CHECK:-}" = "1" ]; then
    echo "NOTE: IUOO_SKIP_SOURCE_CHECK=1, so the source is NOT checked." >&2
    SOURCE_CHECK_STATE="SKIPPED (IUOO_SKIP_SOURCE_CHECK=1)"
    return 0
  fi

  # Refusing is the point. Skipping quietly because the interpreter is absent
  # would leave something that looks checked and is not.
  if ! command -v python3 >/dev/null; then
    echo "REFUSED: no python3 on PATH, so the source cannot be checked." >&2
    echo "Install Python 3.10 or newer, or set IUOO_SKIP_SOURCE_CHECK=1 to" >&2
    echo "proceed without the check." >&2
    exit "${gate_unavailable_code}"
  fi

  if [ -n "${gate_rev}" ]; then
    python3 "${gate_root}/tools/check_source_english.py" --rev "${gate_rev}" || {
      echo >&2
      echo "REFUSED: the source is not publishable, so ${gate_consequence}." >&2
      exit "${gate_failed_code}"; }
    SOURCE_CHECK_STATE="passed (${gate_rev})"
  else
    python3 "${gate_root}/tools/check_source_english.py" || {
      echo >&2
      echo "REFUSED: the source is not publishable, so ${gate_consequence}." >&2
      exit "${gate_failed_code}"; }
    SOURCE_CHECK_STATE="passed (working tree)"
  fi
}
