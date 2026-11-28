#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Second rough library, from a source unrelated to the SARS-CoV-2 tracks: bacterial
# ribosome profiling, aligned here from raw reads rather than taken from a browser
# track.  Doing the alignment locally is the point — it is what makes the quantity
# type known rather than assumed, and it was assuming it that went wrong before.
#
# Two quantities come out of the same alignment and they are NOT the same thing:
#   *.coverage.depth   — samtools depth: how many reads span the position
#   *.readstarts.depth — how many reads BEGIN at the position (5-prime / P-site style)
# Coverage is smooth by construction (a 100 bp read raises 100 consecutive positions);
# read-start density is not.  Never compare roughness across the two.
#
# Requires samtools + bowtie2 (brew install samtools bowtie2).
set -euo pipefail
OUT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
cd "$WORK"

curl -sL "https://eutils.ncbi.nlm.nih.gov/entrez/eutils/efetch.fcgi?db=nuccore&id=NC_002737.2&rettype=fasta&retmode=text" -o ref.fa
bowtie2-build -q ref.fa ref

# First 1e6 reads only: the run is 2.8 GB and the roughness statistic converges long
# before the whole library is needed.  Reads are 100 nt and untrimmed, so --local
# soft-clips the 3' adapter instead of failing to align.
curl -sL -r 0-140000000 "https://ftp.sra.ebi.ac.uk/vol1/fastq/ERR134/040/ERR13430340/ERR13430340.fastq.gz" \
  | gunzip -c 2>/dev/null | head -16000000 > reads.fq
bowtie2 --local -p 4 -x ref -U reads.fq 2> bt2.log | samtools sort -o aln.bam -
samtools index aln.bam
tail -5 bt2.log

samtools depth -a aln.bam | awk '{print $3}' > "${OUT}/SPYO_ERR13430340.coverage.depth"
samtools view -F 0x104 aln.bam \
  | awk '{c[$4]++} END {for (p = 1; p <= 1852433; p++) print (p in c ? c[p] : 0)}' \
  > "${OUT}/SPYO_ERR13430340.readstarts.depth"
