#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""The alphabet axis, in the regime where `Yoochoose` sits.

WHY: the two-variable criterion (within-item cv x sequence length) does NOT explain
`Yoochoose` -- the nearest grid cell (cv 0.5; L=2) gives tau@40 = 0.8842 +/- 0.0067
while `Yoochoose` measures 0.2227, 98.7 standard deviations away. The alphabet is the
one remaining variable not yet measured: the grid has 8 items, `Yoochoose` has 16,004.

The quantity that looks more right than the RAW ALPHABET is the NUMBER OF
OCCURRENCES PER ITEM:
  `Yoochoose` = 527,903 / 16,004 = 33 ; the old grid = 12,000 / 8 = 1,500.
The scale below sweeps that quantity from 1,500 down to 6, passing through 33.

Held fixed: cv_q = 0.5, 12,000 positions in total, uniform external utility, items
drawn uniformly (evenness ~ 1.0). Both L=2 and L=40 are run, to see whether the
alphabet acts INDEPENDENTLY or only on short sequences.
"""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from datagen import SyntheticSpec, generate_synthetic  # noqa: E402

TOTAL_POSITIONS, CV = 12000, 0.5
ALPHABETS = [8, 32, 128, 512, 2048]
LENGTHS = [2, 40]
SEEDS = [20260818, 20260819, 20260820, 20260821, 20260822]

out = Path(__file__).resolve().parents[1] / 'datasets' / 'tierD' / 'alpha_axis'
out.mkdir(parents=True, exist_ok=True)
n = 0
for si, seed in enumerate(SEEDS, 1):
    for A in ALPHABETS:
        for L in LENGTHS:
            spec = SyntheticSpec(name=f'A{A}_L{L}_s{si}', sequence_count=TOTAL_POSITIONS // L,
                                 sequence_length=L, alphabet_size=A, cv_q=CV,
                                 repeat_bias=0.0, external_utility_skew='uniform')
            generate_synthetic(spec, out, master_seed=seed)
            n += 1
print(f'{n} databases in {out}')
for A in ALPHABETS:
    print(f'  alphabet {A:>5}: {TOTAL_POSITIONS//A:>6} occurrences per item')
