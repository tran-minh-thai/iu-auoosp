#!/bin/bash
# SC10(f) extended — the cv_between curve at realistic alphabet sizes.
#
# The original sweep sat at 1,500 positions per item; Yoochoose sits at 33 and
# OnlineRetail at 13. This grid holds total positions at the real datasets' scale
# (~530,000) and varies the alphabet, so positions-per-item varies the way it does
# in reality, and |Σ| = 16384 / 41431 land on the two real densities.
#
# Data is written OUTSIDE the project tree: 30 datasets of half a million
# positions is ~200 MB, and this tree sits on a Drive mount that has twice
# accepted a write and left a zero-byte file.
#
# --repetitions 1 on purpose. Everything read from these runs is machine-invariant
# (Jaccard, Kendall tau, checksums); no timing column from this sweep may be
# quoted, and the full protocol would multiply the cost by fifteen for numbers
# that would then have to be discarded.
set -euo pipefail

ALPHABETS="${ALPHABETS:-8,256,4096,16384,41431}"
CVS="${CVS:-0,0.5,1,2,4,6}"
# Item-frequency skew. ZIPF=0 draws items uniformly, which the first run of this
# sweep did — and that turned out to decide the answer by itself: at |Σ| = 41431
# with uniform items the null arm (cv_between = 0, nothing for internal utility to
# reorder) gave Jaccard 0.111 and tau −0.33, while the same configuration with
# ZIPF=1.0 gave Jaccard 1.0000 and tau +0.99. Uniform items make every pattern
# near-tied, so the top-k becomes a lottery and the metric saturates for reasons
# that have nothing to do with utility. Real item frequencies are skewed. Do not
# read a curve generated at ZIPF=0.
ZIPF="${ZIPF:-1.0}"
TAG="${TAG:-}"
# Sequence geometry. The default 13,250 x 40 matches neither real dataset:
# Yoochoose is 234,300 sequences of average length 2.25 and OnlineRetail is
# 4,383 of average 122. The curve at the default geometry predicts Yoochoose to
# +0.012 but under-predicts OnlineRetail by 0.298, so geometry is the next
# variable to control rather than a detail.
POSITIONS="${POSITIONS:-530000}"
SEQLEN="${SEQLEN:-40}"

PROJECT="<home>/My Drive/Researching/Project_HUSPM/Project_IU-AUNOSP"
SCRATCH="<scratch>"
DATA="$SCRATCH/cvbsweep$TAG"
VENV="$SCRATCH/venv/bin/python"
# Gate results are written to LOCAL DISK and copied in at the end. Writing them
# straight into the project tree failed on the first run: the read-back guard in
# ResultWriter reported "Wrote 2 row(s) … but the file reads back as empty", which
# is the Google Drive mount discarding content — the third time in this project.
# The guard plus `set -e` stopped the sweep after one run instead of producing
# twenty-nine more silent zero-byte files.
STAGING="$SCRATCH/cvbsweep_runs$TAG"
OUT="$PROJECT/results/cv-between-sweep/runs$TAG"


echo "=== generating ==="
cd "$PROJECT/analysis"
"$VENV" -m iuanalysis.gen_cv_between_sweep \
    --out "$DATA" --alphabets "$ALPHABETS" --cv-between "$CVS" --zipf "$ZIPF" \
    --total-positions "$POSITIONS" --sequence-length "$SEQLEN"

echo
echo "=== gates ==="
cd "$PROJECT"
rm -rf "$STAGING"
mkdir -p "$STAGING"

# Dataset names come from the manifest, not from re-deriving them here. A first
# version rebuilt the name from the sweep parameters and disagreed with the
# generator on integer targets — it wrote a8_cvb0p0 and this loop looked for
# a8_cvb0. The guard caught it, but the real fix is to have one source of truth.
"$VENV" - "$DATA/manifest.json" <<'PY' > "$DATA/names.txt"
import json, sys
for d in json.load(open(sys.argv[1]))["datasets"]:
    print(d["dataset"], d["sequence_file"], d["utility_file"], sep="\t")
PY

if [ ! -s "$DATA/names.txt" ]; then
  echo "manifest listed no datasets; stopping" >&2
  exit 1
fi

while IFS=$'\t' read -r name seq util; do
  if [ ! -f "$seq" ] || [ ! -f "$util" ]; then
    echo "MISSING files for $name — generation did not produce them; stopping" >&2
    exit 1
  fi
  echo "--- $name"
  java -Xmx8g -cp core/target/classes iuaunosp.cli.RunGate \
      --sequences "$seq" --utilities "$util" \
      --dataset "$name" --label "$name" \
      --k-values 20,50 --repetitions 1 --warmup 1 --out "$STAGING"
done < "$DATA/names.txt"

echo
echo "=== copying in, then verifying every file survived the mount ==="
rm -rf "$OUT"
mkdir -p "$OUT"
cp -R "$STAGING"/. "$OUT"/
empty=$(find "$OUT" -name raw_results.csv -size 0 | wc -l | tr -d ' ')
staged=$(find "$STAGING" -name raw_results.csv | wc -l | tr -d ' ')
copied=$(find "$OUT" -name raw_results.csv | wc -l | tr -d ' ')
echo "staged=$staged copied=$copied empty_after_copy=$empty"
if [ "$empty" != "0" ] || [ "$staged" != "$copied" ]; then
  echo "The copy did not survive intact. Read the numbers from $STAGING, not from $OUT." >&2
  exit 1
fi
echo "=== done ==="
