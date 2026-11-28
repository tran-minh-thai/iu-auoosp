#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Per-base depth straight from single-sample alignments, which is the only way to
# get a quantity that has not been averaged across samples.  Both files are read
# over HTTPS through their index, so only the requested slice is transferred —
# the CRAM is ~20 GB and the BAM ~5 GB.
#
# Requires samtools (brew install samtools).  REF_PATH lets htslib pull just the
# reference sequences the CRAM needs from EBI, instead of a local GRCh38.
set -euo pipefail
OUT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export REF_PATH="https://www.ebi.ac.uk/ena/cram/md5/%s"
export REF_CACHE="${TMPDIR:-/tmp}/cramref/%2s/%2s/%s"

# 1000 Genomes NA12718, 30x whole-genome, GRCh38 — the window DNA1/DNA2/DNA3 come from.
samtools depth -a -r chr9:105520547-105530546 \
  "https://ftp.sra.ebi.ac.uk/vol1/run/ERR323/ERR3239480/NA12718.final.cram" \
  | awk '{print $3}' > "${OUT}/NA12718.chr9.depth"

# Geuvadis HG00096 lymphoblastoid RNA-seq, GRCh37 — the RPL7A locus, where a
# single-sample library still carries base-to-base structure.
samtools depth -a -r chr9:136210000-136225000 \
  "https://ftp.ebi.ac.uk/pub/databases/microarray/data/experiment/GEUV/E-GEUV-1/processed/HG00096.1.M_111124_6.bam" \
  | awk '{print $3}' > "${OUT}/GEUV_HG00096.rpl7a.depth"

wc -l "${OUT}/NA12718.chr9.depth" "${OUT}/GEUV_HG00096.rpl7a.depth"
