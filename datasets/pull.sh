#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Fetch the shared HUSPM databases into this directory.
#
# The databases are attached to releases rather than tracked in git, so cloning
# the repository gets you the manifest and nothing else. This downloads the
# release tarball, verifies it against the manifest published with that same
# release, and renames the files to the two-file convention this project's
# loader expects: <name>.seq and <name>.util.
#
#   bash datasets/pull.sh                       # latest known-good release
#   bash datasets/pull.sh v1.1.1-seed42-lognormal
#
# Written for bash 3.2 so that it works on a stock macOS shell.
set -euo pipefail

TAG="${1:-v1.2.1-measured-quantity}"
REPO="${HUSPM_DATASETS_REPO:-tran-minh-thai/huspm-datasets}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ARCHIVE="huspm-datasets-${TAG}.tar.gz"

if command -v shasum >/dev/null; then SHA="shasum -a 256"
elif command -v sha256sum >/dev/null; then SHA="sha256sum"
else echo "neither shasum nor sha256sum found on PATH" >&2; exit 1; fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

echo "Release: $TAG"
echo "Downloading $ARCHIVE ..."
curl -fL --progress-bar -o "$tmp/$ARCHIVE" \
    "https://github.com/$REPO/releases/download/$TAG/$ARCHIVE"

# Take the manifest from the release, not from the default branch: the branch
# copy always describes the most recent release, so verifying an older tag
# against it reports every file added since as missing.
curl -fsSL -o "$tmp/MANIFEST.sha256" \
    "https://github.com/$REPO/releases/download/$TAG/MANIFEST.sha256" \
  || curl -fsSL -o "$tmp/MANIFEST.sha256" \
    "https://raw.githubusercontent.com/$REPO/main/MANIFEST.sha256"

echo "Extracting and verifying ..."
tar xzf "$tmp/$ARCHIVE" -C "$tmp"
( cd "$tmp" && $SHA -c MANIFEST.sha256 > /dev/null )

# The release stores each database as <NAME>_seq.txt with SPMF-style
# "item[quantity] -1" tokens and <NAME>_eui.txt with "item:profit". The loader
# reads "item:quantity" and "item profit". Renaming is not enough -- the syntax
# differs -- so convert, and let the converter report anything it cannot map
# rather than write a file the loader will choke on halfway through.
mv "$tmp"/*_seq.txt "$tmp"/*_eui.txt "$HERE/" 2>/dev/null || true
echo "Converting to the internal format ..."
if ! python3 "$HERE/../tools/spmf_release_to_internal.py" --dir "$HERE"; then
  echo "Conversion reported problems; see the warnings above." >&2
  exit 1
fi
count=$(find "$HERE" -maxdepth 1 -name '*.seq' | wc -l | tr -d ' ')

cp "$tmp/MANIFEST.sha256" "$HERE/MANIFEST.sha256"

echo
echo "$count databases in $HERE:"
find "$HERE" -maxdepth 1 -name '*.seq' -exec basename {} .seq \; | sort | sed 's/^/  /'
echo
echo "Manifest of this release kept at datasets/MANIFEST.sha256."
echo "Baseline authors' own data is fetched separately: bash datasets/fetch_upstream.sh"
