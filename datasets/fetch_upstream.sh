#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Fetch the baseline authors' own datasets from their repository.
#
# These files are not redistributed here. They are the authors' work, published
# without a licence file, so this script downloads them from the original location.
# Running the baseline comparison on the authors' own data is the point: any
# difference then comes from the algorithms, not from data we prepared.
#
# No expected checksums are hard-coded. Recording a hash for data we do not
# control would freeze this script against any upstream correction, and a hash
# that was never verified against the real file is worse than none. Instead the
# script checks the structural property the comparison depends on, and writes
# the checksums of what it actually fetched for you to record with your results.
#
#   bash datasets/fetch_upstream.sh          # fetch and verify
#   bash datasets/fetch_upstream.sh --check  # verify what is already here
#
# Written for bash 3.2 so that it works on a stock macOS shell.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST="$HERE/upstream/maue"
BASE="https://raw.githubusercontent.com/wuc567/Pattern-Mining/master/MAUE-Miner/DataSets"

usage () {
  cat <<'TEXT'
usage: bash datasets/fetch_upstream.sh [--check]

Downloads the MAUE-Miner datasets (SDB2 to SDB8, each as a pair of event and
utility files) from wuc567/Pattern-Mining into datasets/upstream/maue/.

Source:  https://github.com/wuc567/Pattern-Mining/tree/master/MAUE-Miner
Paper:   Dong, Liu, Wu. Mining one-off high average utility episodes for process
         event logs. Future Generation Computer Systems, 2025.

The repository carries no licence file, so the data is fetched rather than
redistributed. Cite the paper above if you use it.
TEXT
}

case "${1:-}" in
  -h|--help) usage; exit 0;;
esac

NAMES="SDB2 SDB3 SDB4 SDB5 SDB6 SDB7 SDB8"

if command -v shasum >/dev/null; then SHA="shasum -a 256"
elif command -v sha256sum >/dev/null; then SHA="sha256sum"
else echo "neither shasum nor sha256sum found on PATH" >&2; exit 1; fi

if [ "${1:-}" != "--check" ]; then
  mkdir -p "$DEST"
  echo "Source: $BASE"
  for name in $NAMES; do
    for suffix in "" "_NoExt"; do
      file="${name}${suffix}.txt"
      printf '  %-18s ' "$file"
      if curl -fsSL -o "$DEST/$file" "$BASE/$file"; then
        printf 'ok  %s bytes\n' "$(wc -c < "$DEST/$file" | tr -d ' ')"
      else
        printf 'FAILED\n'
        echo "Could not download $file. The upstream layout may have changed;" >&2
        echo "check https://github.com/wuc567/Pattern-Mining/tree/master/MAUE-Miner" >&2
        exit 1
      fi
    done
  done
  echo
fi

# Structural check that does not depend on a recorded hash: the two files of a
# pair carry one event character and one utility digit per position, so their
# line lengths must agree. This is the property the comparison relies on, and it
# catches a truncated or reformatted download that a size check would miss.
echo "Verifying pair structure ..."
failures=0
for name in $NAMES; do
  events="$DEST/${name}.txt"
  utilities="$DEST/${name}_NoExt.txt"
  if [ ! -f "$events" ] || [ ! -f "$utilities" ]; then
    printf '  %-6s MISSING\n' "$name"; failures=$((failures + 1)); continue
  fi
  mismatch=$(paste <(awk '{print length($0)}' "$events") \
                   <(awk '{print length($0)}' "$utilities") \
             | awk '$1 != $2 { n++ } END { print n + 0 }')
  digits=$(tr -d '\n' < "$utilities" | tr -d '0-9' | wc -c | tr -d ' ')
  zeros=$(tr -d '\n' < "$utilities" | tr -cd '0' | wc -c | tr -d ' ')
  if [ "$mismatch" -eq 0 ] && [ "$digits" -eq 0 ] && [ "$zeros" -eq 0 ]; then
    printf '  %-6s ok   lines match, utilities are digits 1-9\n' "$name"
  else
    printf '  %-6s FAILED  line mismatches=%s  non-digits=%s  zeros=%s\n' \
      "$name" "$mismatch" "$digits" "$zeros"
    failures=$((failures + 1))
  fi
done

echo
$SHA "$DEST"/*.txt > "$DEST/SHA256SUMS"
echo "Checksums of what was fetched: $DEST/SHA256SUMS"
echo "Record them alongside any result measured on this data."

if [ "$failures" -ne 0 ]; then
  echo "$failures dataset(s) failed the structure check." >&2
  exit 1
fi
echo "All 7 datasets present and well formed."

# Their layout is not the one the miner reads, and the external-baseline run
# needs both: their files for their code, ours for ours, over the same bytes.
# Converting here rather than asking for a separate step is the difference
# between a suite that runs and one that records external-baseline as skipped,
# which is what happened on the first genomic campaign.
echo
echo "Converting to the internal format ..."
python3 "$(dirname "$0")/../tools/maue_to_internal.py" --dir "$DEST" --out "$(dirname "$0")"
