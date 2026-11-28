# SPDX-License-Identifier: MIT
# Dataset identity recorded as dataset_sha256 in run_meta.json, shared by run.sh
# and scenarios/run_scenario.sh.
#
#   . "${ROOT}/tools/dataset_digest.sh"
#   DATA_SHA="$(dataset_digest "${SEQ}" "${UTIL}")" || exit 1
#
# Scheme "c2", the one written from 2026-11-28 on:
#
#   c2:<first 16 hex of sha256( hex(sha256(seq')) "\n" hex(sha256(util')) "\n" )>
#
# where seq' and util' are the file bytes with every carriage return removed, and
# hex() is the 64 lowercase hex characters of the digest and nothing else.
#
# Why not "c1". c1 fed the raw bytes and the checksum tool's full output line into
# the outer digest. Both depend on the operating system, so the same data got two
# identities:
#   - the measurement machine (Windows, Git Bash) writes the datasets with CRLF
#     line endings, because tools/spmf_release_to_internal.py opened them in text
#     mode, where Python on Windows turns "\n" into "\r\n";
#   - Git Bash sha256sum prints "<hex> *-" (binary-mode marker), shasum and the
#     macOS sha256sum print "<hex>  -", and the marker was part of the hashed line.
# Measured on SIGN: Windows runs carry c1:c576dbadb1f7438f (CRLF + " *-"), the
# development machine c1:9c3ff35342f58c42 (LF + "  -"), for identical data. A
# reader then had to accept two digests for one file, which is the comparison
# this field exists to make unnecessary.
#
# Removing every CR, not only those before LF, keeps the rule one byte-level
# operation that tr, Python and any other tool perform identically. The datasets
# are whitespace-separated numbers, so a carriage return carries no information
# in them. tools/dataset_digest.py implements the same scheme for readers.
#
# Old values are not rewritten: an artifact's bytes are its audit trail. A "c1:"
# value still identifies data within one operating system; a bare hex value (no
# prefix, written before c1) folded the file path in and identifies nothing
# beyond its own run.
#
# Fails loudly: a missing tool, an unreadable file or a malformed digest prints a
# reason and returns non-zero, so a run never records an empty identity.
#
# Written for bash 3.2 so that it works on a stock macOS shell.

_dataset_digest_tool () {
  if command -v sha256sum >/dev/null 2>&1; then echo "sha256sum"
  elif command -v shasum >/dev/null 2>&1; then echo "shasum -a 256"
  else
    echo "dataset_digest: neither sha256sum nor shasum found on PATH" >&2
    return 1
  fi
}

# Print the 64 hex characters of the sha256 of stdin, whatever suffix the tool
# appends ("  -", " *-"). Refuses anything that is not exactly 64 lowercase hex.
_dataset_digest_hex () {
  local tool line hex
  tool="$(_dataset_digest_tool)" || return 1
  line="$($tool)" || { echo "dataset_digest: '$tool' failed" >&2; return 1; }
  hex="${line%% *}"
  case "$hex" in
    *[!0-9a-f]*|"")
      echo "dataset_digest: unexpected output from '$tool': $line" >&2; return 1;;
  esac
  if [ "${#hex}" -ne 64 ]; then
    echo "dataset_digest: unexpected output from '$tool': $line" >&2; return 1
  fi
  printf '%s\n' "$hex"
}

# dataset_digest SEQ UTIL  ->  prints c2:<16 hex>
dataset_digest () {
  local seq="$1" util="$2" a b outer
  if [ ! -r "$seq" ]; then echo "dataset_digest: cannot read $seq" >&2; return 1; fi
  if [ ! -r "$util" ]; then echo "dataset_digest: cannot read $util" >&2; return 1; fi
  a="$(tr -d '\r' < "$seq" | _dataset_digest_hex)" || return 1
  b="$(tr -d '\r' < "$util" | _dataset_digest_hex)" || return 1
  outer="$(printf '%s\n%s\n' "$a" "$b" | _dataset_digest_hex)" || return 1
  printf 'c2:%s\n' "$(printf '%s' "$outer" | cut -c1-16)"
}
