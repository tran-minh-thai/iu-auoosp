# SPDX-License-Identifier: MIT
"""Rebuild the bacterial ladder from the deeper alignment.

The point of the extra reads is reach, not precision: at 1e6 reads no window was
free of zeros below w=12, which capped the ladder at roughness 0.30 — inside the
band where the viral ladder also loses only 2-10%. Only rungs above 0.30 can test
the rough regime, so the script searches for the *widest* usable window and takes
the smallest w that keeps it zero-free.
"""
import json, shutil, statistics as st, sys
from pathlib import Path

# Resolved from this file's own location, not hard-coded: the absolute path
# that used to sit here named one developer's home directory, so the script
# ran nowhere else — including on the independent machine the real timing
# experiment has to run on.
DATA = Path(__file__).resolve().parent.parent / 'nettree'
HERE = Path(__file__).resolve().parent
GENOME_LENGTH = 1852433
STARTS = HERE / 'spyo' / 'starts4m.tsv'
REFERENCE = HERE / 'spyo' / 'ref.fa'
WIDTHS = [2, 3, 4, 6, 8, 12, 16, 24, 32, 48]
PREFIX = sys.argv[1] if len(sys.argv) > 1 else 'SPYO4M_ribo'

counts = [0.0] * GENOME_LENGTH
for line in STARTS.read_text().splitlines():
    position, count = line.split()
    counts[int(position) - 1] = float(count)
print(f'positions with a read start: {sum(1 for v in counts if v > 0)} / {GENOME_LENGTH}')


def smoothed(values, width):
    if width == 1:
        return values[:]
    out = [0.0] * len(values)
    for i in range(len(values)):
        lo = max(0, i - width // 2)
        hi = min(len(values), lo + width)
        out[i] = sum(values[lo:hi]) / (hi - lo)
    return out


def roughness(values, span=8):
    """Local roughness, matching ExactSelectionPolicy.localRoughness.

    That Java function is the definition the project decides by: assess() uses it
    to judge whether exact occurrence selection is needed. Two copies of one
    definition drift, so this one is written to match it rather than to look
    reasonable on its own.

    The loop used to stop at len(values) - span, which drops the last window. On a
    single track of thousands of positions that shifts the fourth decimal at most,
    which is exactly why it went unnoticed until a copy of the same code was run
    over short sequences, where it moved the figure by 0.13.
    """
    if len(values) < 2:
        return 0.0
    width = min(span, len(values))
    scores = []
    for i in range(len(values) - width + 1):
        window = values[i:i + width]
        mean = st.mean(window)
        if mean > 0:
            scores.append(st.pstdev(window) / mean)
    return st.mean(scores) if scores else 0.0


def longest_common_positive(smooth_by_width, widths, lo, hi):
    """Widest interval inside [lo,hi) positive at every width, so all rungs share
    one item sequence — without that the ladder is not a controlled comparison."""
    best = (0, 0)
    run = None
    for i in range(lo, hi):
        if all(smooth_by_width[w][i] > 0 for w in widths):
            if run is None:
                run = i
        else:
            if run is not None and i - run > best[1] - best[0]:
                best = (run, i)
            run = None
    if run is not None and hi - run > best[1] - best[0]:
        best = (run, hi)
    return best


# Search the read-densest 200 kb, then keep dropping the smallest width until the
# shared window is long enough to mine.
block = max(range(0, GENOME_LENGTH - 200000, 20000),
            key=lambda a: sum(counts[a:a + 200000]))
segment = counts[block:block + 200000]
print(f'richest segment: [{block},{block + 200000})  total reads {sum(segment):.0f}')

smooth_by_width = {w: smoothed(segment, w) for w in WIDTHS}
widths = list(WIDTHS)
while widths:
    a, b = longest_common_positive(smooth_by_width, widths, 0, len(segment))
    print(f'  at w >= {widths[0]}: shared window of {b - a}')
    if b - a >= 1300:
        break
    widths = widths[1:]
if not widths or b - a < 1300:
    raise SystemExit('no shared window is long enough; more reads are needed')

reference = ''.join(l.strip() for l in REFERENCE.read_text().splitlines()
                    if not l.startswith('>')).upper()
window = reference[block + a:block + b]
if set(window) - set('ACGT'):
    raise SystemExit('the window holds a character outside ACGT')
code = {'A': '1', 'C': '2', 'G': '3', 'T': '4'}

print(f'\nwindow used: NC_002737.2:{block + a}-{block + b}  ({b - a} positions)')
for width in widths:
    quantity = smooth_by_width[width][a:b]
    name = f'{PREFIX}_r{width}'
    (DATA / f'{name}.seq').write_text(
        ' '.join(f'{code[window[i]]}:{quantity[i]:.6g}' for i in range(b - a)) + '\n')
    for extension in ('util', 'charmap'):
        shutil.copyfile(DATA / f'COV.{extension}', DATA / f'{name}.{extension}')
    mean = st.mean(quantity)
    (DATA / f'{name}.quantity.json').write_text(json.dumps({
        'protocol': 'measured, resolution-reduced',
        'source': 'ENA ERR13430340, Streptococcus pyogenes M1 GAS Ribo-Seq; first 4e6 reads, '
                  'bowtie2 --local to NC_002737.2',
        'quantity_type': 'read-start (5-prime) density, NOT coverage depth',
        'transform': f'mean over a {width}-base window',
        'window_on_NC_002737.2': [block + a, block + b],
        'positions': b - a,
        'window_bases': width,
        'local_roughness_span8': roughness(quantity),
        'quantity_cv': st.pstdev(quantity) / mean,
        'external_utility': 'copied unchanged from COV.util',
    }, indent=2) + '\n')
    print(f'{name:18s} w={width:3d} roughness {roughness(quantity):.4f}')
