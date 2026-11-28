# SPDX-License-Identifier: MIT
"""Pull many per-base bigWig tracks so the roughness axis can be sampled.

Positions the track never covers are recorded as 0 rather than dropped: a
position with no read is a measured zero, and omitting it would shorten the
vector and break alignment with the sequence.
"""
import json, sys, urllib.request, pathlib

pathlib.Path('genome').mkdir(exist_ok=True)

def pull(genome, chrom, lo, hi, track, out):
    length = hi - lo
    depth = [0.0] * length
    for begin in range(lo, hi, 10000):
        stop = min(begin + 10000, hi)
        url = (f"https://api.genome.ucsc.edu/getData/track?genome={genome};track={track}"
               f";chrom={chrom};start={begin};end={stop}")
        try:
            with urllib.request.urlopen(url, timeout=180) as handle:
                payload = json.load(handle)
        except Exception as error:
            return f"download failed: {error}"
        rows = payload.get(track)
        if rows is None:
            rows = payload.get(chrom)
        if isinstance(rows, dict):
            rows = rows.get(chrom, [])
        if rows is None:
            return f"no data; keys returned: {list(payload)[:6]}"
        for row in rows:
            for position in range(max(row['start'], begin), min(row['end'], stop)):
                depth[position - lo] = row['value']
    pathlib.Path(out).write_text('\n'.join(f'{v:g}' for v in depth) + '\n')
    return f"{length} positions, {sum(1 for v in depth if v == 0)} zero"

VIRUS = [f'{assay}_{hour}hr_{rep}'
         for hour, assays in [(5, ['mRNA-seq', 'LTM', 'Harr', 'CHX']),
                              (7, ['mRNA-seq', 'LTM', 'Harr', 'CHX']),
                              (24, ['mRNA-seq', 'LTM', 'Harr', 'CHX'])]
         for assay in assays for rep in (1, 2)]

for track in VIRUS:
    print(f"{track:22s} {pull('wuhCor1', 'NC_045512v2', 0, 29903, track, f'genome/{track}.depth')}", flush=True)
