#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Quantity-uncertainty propagation and the sequence bootstrap of the ranking comparison.
#
#   bash run_quantity_uncertainty.sh <out-root> <draws> <families> <bootstrap> <database> [<database> ...]
#
# Per database: RunQuantityUncertainty over rel-sd 0.01,0.05,0.10,0.20 and the given families with
# <draws> draws each, then <bootstrap> sequence resamples of the quantities-versus-one comparison
# (0 skips it). Counts only: any machine gives the same values, so the outputs go to
# <out-root>/quantity_uncertainty/ and <out-root>/ranking_bootstrap/ under results-invariant.
#
# Resumable: a database whose run finished leaves <out-root>/.../<database>.done and is skipped
# when the same command is run again; an interrupted one leaves no marker and is run again whole.
#
# Written for bash 3.2 (stock macOS) and Git Bash on Windows.
set -euo pipefail

if [ "$#" -lt 5 ]; then
  sed -n '3,13p' "$0"
  exit 2
fi
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="$1"; DRAWS="$2"; FAMILIES="$3"; BOOT="$4"; shift 4
CP="${ROOT}/core/target/classes"
if [ ! -f "${CP}/iuauoosp/cli/RunQuantityUncertainty.class" ]; then
  echo "core/target/classes has no RunQuantityUncertainty: build first (bash run.sh build)." >&2
  exit 1
fi
if [ -n "$(git -C "${ROOT}" status --porcelain -- core run_quantity_uncertainty.sh)" ]; then
  echo "core/ or this script has uncommitted changes; the runs would record a commit that did not run." >&2
  exit 1
fi
mkdir -p "${OUT}/quantity_uncertainty" "${OUT}/ranking_bootstrap"

for db in "$@"; do
  if [ -f "${ROOT}/datasets/${db}.seq" ]; then d="${ROOT}/datasets"; else d="${ROOT}/datasets/nettree"; fi
  if [ ! -f "${d}/${db}.seq" ]; then
    echo "no database ${db} in datasets/ or datasets/nettree/" >&2
    exit 1
  fi
  if [ ! -f "${OUT}/quantity_uncertainty/${db}.done" ]; then
    java -Xmx8g -cp "${CP}" iuauoosp.cli.RunQuantityUncertainty --sequences "${d}/${db}.seq" \
      --utilities "${d}/${db}.util" --dataset "${db}" --out "${OUT}/quantity_uncertainty" \
      --draws "${DRAWS}" --families "${FAMILIES}" --label "${db}" > "${OUT}/quantity_uncertainty/${db}.log" 2>&1
    touch "${OUT}/quantity_uncertainty/${db}.done"
    echo "${db}: quantity uncertainty done"
  fi
  if [ "${BOOT}" -gt 0 ] && [ ! -f "${OUT}/ranking_bootstrap/${db}.done" ]; then
    java -Xmx8g -cp "${CP}" iuauoosp.cli.RunQuantityUncertainty --sequences "${d}/${db}.seq" \
      --utilities "${d}/${db}.util" --dataset "${db}" --out "${OUT}/ranking_bootstrap" \
      --bootstrap "${BOOT}" --label "${db}" > "${OUT}/ranking_bootstrap/${db}.log" 2>&1
    touch "${OUT}/ranking_bootstrap/${db}.done"
    echo "${db}: ranking bootstrap done"
  fi
done
