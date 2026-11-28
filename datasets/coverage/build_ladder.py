# SPDX-License-Identifier: MIT
"""Build a roughness ladder from one measured coverage track.

The knob is the resolution the track is read at: the quantity at a position is
the mean depth over a w-base window, which is the same measurement viewed
coarsely — the form every bigWig already stores at its zoom levels.  It is a
declared design decision, not a harmless preprocessing step: it changes the
quantity, and the whole point is that it changes local roughness while leaving
the sequence, the external-utility table and the occurrence structure identical.
That is what makes the ladder a controlled experiment on roughness alone.

Smoothing also removes the zero positions that the strictly-positive internal
utility forbids, so the full genome is usable rather than a hand-picked window.
"""
import json, shutil, statistics as st
from pathlib import Path

DATA = Path(__file__).resolve().parent.parent / 'nettree'
DEPTH = Path(__file__).resolve().parent / 'mRNA-seq_24hr_1.depth'
LENGTH = 29850
WIDTHS = [2, 3, 4, 6, 8, 12, 16, 24, 32]

items = [token.split(':')[0] for token in (DATA / 'COV.seq').read_text().split()][:LENGTH]
raw = [float(line) for line in DEPTH.read_text().split()]


def smoothed(values, width):
    if width == 1:
        return values[:]
    out = []
    for i in range(len(values)):
        lo = max(0, i - width // 2)
        hi = min(len(values), lo + width)
        out.append(sum(values[lo:hi]) / (hi - lo))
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


for width in WIDTHS:
    quantity = smoothed(raw, width)[:LENGTH]
    if min(quantity) <= 0:
        raise SystemExit(f'w={width} still holds a zero; the model forbids it')
    name = f'COV_rna24_r{width}'
    (DATA / f'{name}.seq').write_text(
        ' '.join(f'{items[i]}:{quantity[i]:.6g}' for i in range(LENGTH)) + '\n')
    for extension in ('util', 'charmap'):
        shutil.copyfile(DATA / f'COV.{extension}', DATA / f'{name}.{extension}')
    mean = st.mean(quantity)
    (DATA / f'{name}.quantity.json').write_text(json.dumps({
        'protocol': 'measured, resolution-reduced',
        'source': 'UCSC wuhCor1 track mRNA-seq_24hr_1 (Vero6 mRNA-seq depth, 24 hpi, rep 1)',
        'transform': f'mean depth over a {width}-base window — the same measurement read '
                     f'at coarser resolution',
        'positions': LENGTH,
        'window_bases': width,
        'local_roughness_span8': roughness(quantity),
        'quantity_cv': st.pstdev(quantity) / mean,
        'quantity_min': min(quantity),
        'quantity_max': max(quantity),
        'external_utility': 'copied unchanged from COV.util',
    }, indent=2) + '\n')
    print(f'{name:16s} w={width:3d}  roughness {roughness(quantity):.4f}')
