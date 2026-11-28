#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Separate the TAIL of the quantity distribution from cv: hold cv fixed, vary the tail.

WHY. SC41 measured Spearman(tau@40, q_max/median) = -0.9886 over 11 real databases,
stronger than the within-item cv (-0.7790) and the global cv (-0.9704). But the
three earlier synthetic grids all draw LOGNORMAL quantities, and under a lognormal
cv and tail weight MOVE TOGETHER, so those grids cannot separate the two. What is
known so far is that the tail ranks better; not whether the tail is the CAUSE or
only a better companion.

HOW. A two-point distribution: a fraction (1-p) of positions carries the value 1,
a fraction p carries the value M. Then:
    mean      mu  = 1 + p(M-1)
    variance      = p(1-p)(M-1)^2
    cv            = sqrt(p(1-p))(M-1) / (1 + p(M-1))
    median        = 1  (when p < 0.5)  ->  q_max / median = M
For each M, SOLVE for p so that cv sits at a preset level. M then sweeps by
thousands of times while cv STAYS PUT -- exactly what the other three grids cannot do.

If tau separates by M at fixed cv -> the tail is the real axis.
If tau is flat -> the global cv is the right quantity, and the tail only correlates.
"""
import hashlib
import json
import math
import sys
from pathlib import Path

CV_TARGET = 0.5
M_LIST = [3, 10, 30, 100]
# THE SAMPLE SIZE IS CONSTRAINED, not a free choice. Holding cv = 0.5 with
# max/median = M needs p ~ 0.25/M^2, so the expected number of spikes is
# N*p ~ 0.25*N/M^2. At least 30 spikes needs N >= 120*M^2. A first run at N = 12,000
# left THREE OF FIVE CELLS DEGENERATE: M >= 100 produced no spike at all, measured
# cv = 0 and measured max = 1, while the ANALYTIC cv still said 0.5000. That is why
# the file is MEASURED after it is written rather than trusting the formula.
ALPHABET, LENGTH, SEQUENCES = 8, 8, 150000        # 1,200,000 positions
SEEDS = [20260818, 20260819, 20260820, 20260821, 20260822]


def cv_of(p, M):
    mu = 1.0 + p * (M - 1.0)
    var = p * (1.0 - p) * (M - 1.0) ** 2
    return math.sqrt(var) / mu


def solve_p(M, cv_target):
    """Find p in (0, 0.5) with cv = cv_target. Return None when it cannot be reached."""
    # cv rises then falls in p; only the rising branch, i.e. small p, is searched.
    lo, hi = 1e-12, 0.5
    if cv_of(hi, M) < cv_target and max(cv_of(x / 1000.0, M) for x in range(1, 501)) < cv_target:
        return None
    # rising branch: find the maximising p*, then bisect on [0, p*]
    best_p, best = lo, 0.0
    for i in range(1, 5001):
        p = i / 10000.0
        c = cv_of(p, M)
        if c > best:
            best, best_p = c, p
    if best < cv_target:
        return None
    lo, hi = 1e-12, best_p
    for _ in range(200):
        mid = (lo + hi) / 2
        if cv_of(mid, M) < cv_target:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


class Rng:
    """Deterministic generator independent of numpy: one seed per file name."""

    def __init__(self, name, seed):
        h = hashlib.sha256(f"{seed}:{name}".encode()).digest()
        self.s = int.from_bytes(h[:8], "big") | 1

    def next(self):
        self.s = (self.s * 6364136223846793005 + 1442695040888963407) & ((1 << 64) - 1)
        return ((self.s >> 11) & ((1 << 53) - 1)) / float(1 << 53)

    def item(self, alphabet):
        return 1 + int(self.next() * alphabet)


def main():
    out = Path(__file__).resolve().parents[1] / 'datasets' / 'tierD' / 'tail_axis'
    out.mkdir(parents=True, exist_ok=True)
    skipped, written = [], 0
    for si, seed in enumerate(SEEDS, 1):
        for M in M_LIST:
            p = solve_p(M, CV_TARGET)
            if p is None:
                if si == 1:
                    skipped.append((M, f"cv {CV_TARGET} cannot be reached with M={M}"))
                continue
            name = f'T{M}_s{si}'
            rng = Rng(name + '.seq', seed)
            seq = out / f'{name}.seq'
            with seq.open('w') as fh:
                for _ in range(SEQUENCES):
                    toks = []
                    for _ in range(LENGTH):
                        it = min(rng.item(ALPHABET), ALPHABET)
                        q = M if rng.next() < p else 1
                        toks.append(f'{it}:{q:g}')
                    fh.write(' '.join(toks) + '\n')
            with (out / f'{name}.util').open('w') as fh:
                fh.write('# item unit_profit\n')
                for i in range(1, ALPHABET + 1):
                    fh.write(f'{i} 1\n')      # UNIFORM external utility: this channel is switched off
            # MEASURE the file just written. The formula says cv = 0.5; the file is
            # the evidence. A cell off by more than 20% is reported, not left silent.
            vals = []
            for line in seq.read_text().splitlines():
                for tok in line.split():
                    vals.append(float(tok[tok.rfind(':') + 1:]))
            mu_measured = sum(vals) / len(vals)
            var_measured = sum((v - mu_measured) ** 2 for v in vals) / len(vals)
            cv_measured = (var_measured ** 0.5) / mu_measured
            spikes = sum(1 for v in vals if v > 1)
            if si == 1:
                flag = '  <-- OFF TARGET' if abs(cv_measured - CV_TARGET) > 0.2 * CV_TARGET else ''
                print(f'  M={M:>5}  p={p:.4g}  analytic cv={cv_of(p, M):.4f}  '
                      f'MEASURED cv={cv_measured:.4f}  spikes={spikes:>7}{flag}')
            (out / f'{name}.quantity.json').write_text(json.dumps({
                'protocol': 'two-point, cv held fixed',
                'master_seed': seed, 'cv_target': CV_TARGET,
                'cv_analytic': cv_of(p, M), 'M': M, 'p': p,
                'max_over_median_analytic': M,
                'cv_measured': cv_measured, 'spikes': spikes, 'positions': len(vals),
            }, indent=1))
            written += 1
    for M, reason in skipped:
        print(f'  SKIPPED M={M}: {reason}', file=sys.stderr)
    print(f'\n{written} databases in {out}')


if __name__ == '__main__':
    main()
