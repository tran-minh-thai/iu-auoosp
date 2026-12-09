#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# External-utility sensitivity of the quantity CV and of the quantities-versus-one ranking.
#
#   bash tools/run_external_utility_sensitivity.sh <work-dir>
#
# Runs from the repository root after `mvn -q -o package` in core/ and after
# `bash datasets/pull.sh`. For each database it measures the original and every
# variant built by tools/external_utility_variants.py with the same two runners:
# RunDatasetTable (quantity CV and roughness) and RunRankingExport (full-model
# ranking versus quantities forced to one, k = 10, 20, 50, 100).
#   transactional (BMS1, SIGN, FIFA, ONLINE_RETAIL_II_ALL): gcd recovery of the split
#   genomic (five databases): three random utility draws and the all-ones assignment
set -euo pipefail
WORK="${1:?work directory}"
JAR=core/target/iuoo-miner-0.1.0-SNAPSHOT.jar
mkdir -p "$WORK/var" "$WORK/runs"

measure() {  # name label seq util
  local name="$1" label="$2" seq="$3" util="$4"
  java -Xmx8g -cp "$JAR" iuauoosp.cli.RunDatasetTable --datasets "$name=${seq%.seq}" \
      --out "$WORK/runs/$name/$label/table" --label "$label" > /dev/null
  java -Xmx8g -cp "$JAR" iuauoosp.cli.RunRankingExport --sequences "$seq" --utilities "$util" \
      --dataset "$name" --out "$WORK/runs/$name/$label/ranking" --label "$label" > /dev/null
  echo "done $name $label"
}

for n in BMS1 SIGN FIFA ONLINE_RETAIL_II_ALL; do
  python3 -I tools/external_utility_variants.py --sequences datasets/$n.seq --utilities datasets/$n.util \
      --name $n --out "$WORK/var/$n" --mode recover > "$WORK/var/$n.recovery.json"
  measure $n original datasets/$n.seq datasets/$n.util
  measure $n recovered "$WORK/var/$n/recovered/$n.seq" "$WORK/var/$n/recovered/$n.util"
done
for n in COV_ivtcov COV_rna07w COV_rna24w DNA1_gnomad RPL7A_geuv; do
  python3 -I tools/external_utility_variants.py --sequences datasets/nettree/$n.seq \
      --utilities datasets/nettree/$n.util --name $n --out "$WORK/var/$n" --mode weights \
      --equal-weights > "$WORK/var/$n.weights.json"
  measure $n original datasets/nettree/$n.seq datasets/nettree/$n.util
  for v in weights_seed1 weights_seed2 weights_seed3 weights_equal; do
    measure $n $v "$WORK/var/$n/$v/$n.seq" "$WORK/var/$n/$v/$n.util"
  done
done
