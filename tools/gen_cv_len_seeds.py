#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Five seeds for every cell of the within-item cv x sequence length grid.

WHY: at first each cell had one seed, so differences of 0.05-0.2 between cells could
NOT be told apart from seed noise. The cv effect (0.99 -> 0.35) is too large to be
noise; the length effect is NOT YET known to be. Without repetitions that table must
not be used to build a selector.
"""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from datagen import SyntheticSpec, generate_synthetic  # noqa: E402

TOTAL_POSITIONS, ALPHABET = 12000, 8
CV = [('c0p05', 0.05), ('c0p5', 0.5), ('c2p0', 2.0)]
LENGTHS = [2, 3, 8, 40]
SEEDS = [20260818, 20260819, 20260820, 20260821, 20260822]

out = Path(__file__).resolve().parents[1] / 'datasets' / 'tierD' / 'cvlen_seeds'
out.mkdir(parents=True, exist_ok=True)
n = 0
for si, seed in enumerate(SEEDS, 1):
    for cv_name, cv in CV:
        for L in LENGTHS:
            spec = SyntheticSpec(name=f'{cv_name}_L{L}_s{si}', sequence_count=TOTAL_POSITIONS // L,
                                 sequence_length=L, alphabet_size=ALPHABET, cv_q=cv,
                                 repeat_bias=0.0, external_utility_skew='uniform')
            generate_synthetic(spec, out, master_seed=seed)
            n += 1
print(f'{n} databases in {out}')
