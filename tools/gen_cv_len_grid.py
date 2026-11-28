#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""A two-way grid: within-item cv x sequence length.

WHY THIS GRID, and why NOT a grid of cv x evenness (planned, then dropped):
`OnlineRetail` has evenness 0.0918 -- LOWER than `Yoochoose` (0.1331) -- yet its
tau@20 is 0.9579 against 0.2808. Evenness does not tell the two apart, so it is NOT
the second variable. What does: `Yoochoose` has a median sequence length of 2, and
71.3% of its sequences are SHORTER than a pattern of length 3, while the other three
databases have 100% of their sequences long enough.

Hypothesised mechanism: a sequence shorter than the pattern holds no occurrence; a
sequence just long enough holds EXACTLY ONE. Then maximum-weight selection -- the
core of WMNOS -- has nothing to choose from, so the quantity goes STRAIGHT into the
score instead of being smoothed by the selection. That is why the effect is LARGER
rather than smaller.

The region nobody has measured: the shortest `nseqcv/` scale is 12 long (0% of
sequences < 3) and the `len4/` scale starts at 2,000; both pin the within-item cv
at 0.18-0.19, while the real data sweeps up to 2.31.

Held fixed: alphabet 8, 12,000 positions in total, evenness ~ 1.0 (repeat_bias = 0),
uniform external utility. Only the two knobs above change.
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from datagen import SyntheticSpec, generate_synthetic  # noqa: E402

TOTAL_POSITIONS = 12000
ALPHABET = 8
MASTER_SEED = 20260818

# cv covers the range MEASURED on real data: 0.017 (DNA1_gnomad) -> 2.310 (RPL7A_geuv)
CV = [('c0p05', 0.05), ('c0p5', 0.5), ('c2p0', 2.0)]
# length: the first two steps sit AT and BELOW the pattern length (3), where `Yoochoose` lives
LENGTHS = [2, 3, 8, 40]


def main():
    out = Path(__file__).resolve().parents[1] / 'datasets' / 'tierD' / 'cvlen'
    out.mkdir(parents=True, exist_ok=True)
    rows = []
    for cv_name, cv in CV:
        for L in LENGTHS:
            n = TOTAL_POSITIONS // L
            spec = SyntheticSpec(
                name=f'{cv_name}_L{L}',
                sequence_count=n,
                sequence_length=L,
                alphabet_size=ALPHABET,
                cv_q=cv,
                repeat_bias=0.0,
                external_utility_skew='uniform',
            )
            seq, _ = generate_synthetic(spec, out, master_seed=MASTER_SEED)
            rows.append((spec.name, n, L, n * L, cv))
            print(f'  {spec.name:<12}{n:>7,} sequences x {L:>3} = {n*L:>7,} positions   cv_q={cv}')
    print(f'\n{len(rows)} cells in {out}')


if __name__ == '__main__':
    main()
