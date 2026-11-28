# SPDX-License-Identifier: MIT
# Refuse to publish a history that still contains commits the 2026-09-25
# rewrite removed. Shared by push_results.sh, the one script that runs git push.
#
#   . "${ROOT}/tools/history_gate.sh"
#   refuse_if_history_was_rewritten "${ROOT}" <refused-code>
#
# Commits 62 to 112 of main were rewritten and the repository was recreated, so
# a checkout made before that date still holds the old commits. Git itself stops
# the ordinary cases: a plain pull refuses the divergent branches, a push is
# rejected as a non-fast-forward, and a rebasing pull drops the old commits. The
# case it does not stop is a person resolving the merge conflict by hand and
# publishing the merge: the push is then a fast-forward and carries every old
# commit back to GitHub. This gate refuses exactly that.
#
# The old hashes come from COMMIT_MAP.tsv, which names every rewritten commit.
# A missing map, or one with no hash in it, is a refusal: the check would then
# compare against nothing and pass whatever it was given.
#
# Written for bash 3.2, and for Git Bash on Windows: no process substitution,
# no interval expressions in awk.

refuse_if_history_was_rewritten () {
  gate_root="$1"
  gate_code="$2"
  gate_map="${gate_root}/COMMIT_MAP.tsv"
  gate_section="the section on resynchronising after the history rewrite in MEASUREMENT_RUNBOOK.md"

  if [ ! -f "${gate_map}" ]; then
    echo "REFUSED: ${gate_map} does not exist, so this checkout cannot be checked" >&2
    echo "for commits the history rewrite removed. Nothing was published." >&2
    exit "${gate_code}"
  fi

  gate_tmp="$(mktemp -d)"
  awk -F'\t' 'length($1) == 40 && $1 ~ /^[0-9a-f]+$/ { print $1 }' \
      "${gate_map}" > "${gate_tmp}/rewritten"
  git -C "${gate_root}" rev-list HEAD > "${gate_tmp}/head"
  gate_rewritten="$(wc -l < "${gate_tmp}/rewritten" | tr -d ' ')"
  gate_head="$(wc -l < "${gate_tmp}/head" | tr -d ' ')"
  gate_found="$(grep -Fxf "${gate_tmp}/rewritten" "${gate_tmp}/head" || true)"
  rm -rf "${gate_tmp}"

  if [ "${gate_rewritten}" -eq 0 ]; then
    echo "REFUSED: ${gate_map} lists no commit hash, so the history check would" >&2
    echo "compare against nothing. Nothing was published." >&2
    exit "${gate_code}"
  fi

  if [ -n "${gate_found}" ]; then
    gate_count="$(echo "${gate_found}" | wc -l | tr -d ' ')"
    echo "REFUSED: HEAD still contains ${gate_count} of the ${gate_rewritten} commits the" >&2
    echo "history rewrites (2026-09-25, 2026-11-28) removed, for example:" >&2
    echo "${gate_found}" | head -3 | sed 's/^/  /' >&2
    echo "Publishing would put them back on GitHub. This checkout predates a" >&2
    echo "rewrite: follow ${gate_section}," >&2
    echo "then run this again. Nothing was published." >&2
    exit "${gate_code}"
  fi

  echo "history check: ${gate_head} commits in HEAD, ${gate_rewritten} rewritten commits" \
       "in COMMIT_MAP.tsv, 0 in common"
}
