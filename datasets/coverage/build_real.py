# SPDX-License-Identifier: MIT
"""Build IU-AUNOSP datasets whose internal utility is measured, not generated.

Only the quantity column changes.  The item sequence and the external-utility
table are copied byte-for-byte from the existing synthetic datasets, so a run on
`COV` and a run on `COV_ivtcov` differ in exactly one variable — where the
quantities came from.  Depths are written raw, unscaled: average utility is
linear in the quantity, so a global factor cannot change which occurrence set is
optimal, and rescaling would only obscure the measurement.
"""
import json, shutil
from pathlib import Path

# Resolved from this file's own location, not hard-coded: the absolute path
# that used to sit here named one developer's home directory, so the script
# ran nowhere else — including on the independent machine the real timing
# experiment has to run on.
DATA = Path(__file__).resolve().parent.parent / 'nettree'
HERE = Path(__file__).resolve().parent

# (new name, source dataset, depth file, how many positions, provenance)
BUILDS = [
    ('COV_ivtcov',    'COV',    'genome/kimIvtCov.depth',            29903,
     'UCSC wuhCor1 track kimIvtCov (/gbdb/wuhCor1/bbi/IVT.bw): nanopore coverage of '
     'in-vitro-transcribed RNA, Kim et al. 2020'),
    ('VIRUS1_ivtcov', 'VIRUS1', 'genome/kimIvtCov.depth',             7000, 'same track, first 7000 bases'),
    ('VIRUS2_ivtcov', 'VIRUS2', 'genome/kimIvtCov.depth',             9000, 'same track, first 9000 bases'),
    ('COV_rna24',     'COV',    'genome/mRNA-seq_24hr_1.depth',      29903,
     'UCSC wuhCor1 track mRNA-seq_24hr_1: Vero6 mRNA-seq read depth, 24 hpi, replicate 1'),
    ('COV_rna07',     'COV',    'genome/mRNA-seq_7hr_1.depth',       29903,
     'UCSC wuhCor1 track mRNA-seq_7hr_1: Calu3 mRNA-seq read depth, 7 hpi, replicate 1'),
    ('DNA1_gnomad',   'DNA1',   'genome/gnomad3MeanCoverage.chr9.depth', 6000,
     'UCSC hg38 track gnomad3MeanCoverage over chr9:105520546+, mean depth across '
     '76156 gnomAD v3 genomes'),
    ('DNA2_gnomad',   'DNA2',   'genome/gnomad3MeanCoverage.chr9.depth', 8000, 'same track'),
    ('DNA3_gnomad',   'DNA3',   'genome/gnomad3MeanCoverage.chr9.depth', 10000, 'same track'),
]

for name, source, depth_file, length, provenance in BUILDS:
    depth = [float(x) for x in (HERE / depth_file).read_text().split()]
    if len(depth) < length:
        raise SystemExit(f'{name}: depth vector holds {len(depth)} values, needs {length}')
    items = [token.split(':')[0] for token in (DATA / f'{source}.seq').read_text().split()]
    if len(items) != length:
        raise SystemExit(f'{name}: {source}.seq holds {len(items)} items, expected {length}')

    (DATA / f'{name}.seq').write_text(
        ' '.join(f'{item}:{depth[i]:g}' for i, item in enumerate(items)) + '\n')
    shutil.copyfile(DATA / f'{source}.util', DATA / f'{name}.util')
    shutil.copyfile(DATA / f'{source}.charmap', DATA / f'{name}.charmap')

    used = depth[:length]
    mean = sum(used) / len(used)
    variance = sum((v - mean) ** 2 for v in used) / len(used)
    (DATA / f'{name}.quantity.json').write_text(json.dumps({
        'protocol': 'measured',
        'source': provenance,
        'derived_from': source,
        'positions': length,
        'zero_positions': sum(1 for v in used if v == 0),
        'distinct_values': len(set(used)),
        'quantity_min': min(used),
        'quantity_max': max(used),
        'quantity_mean': mean,
        'quantity_cv': (variance ** 0.5) / mean if mean else None,
        'external_utility': f'copied unchanged from {source}.util',
    }, indent=2) + '\n')
    print(f'{name:15s} {length:6d} positions  cv {(variance**0.5)/mean:.3f}  '
          f'{len(set(used)):6d} distinct values')
