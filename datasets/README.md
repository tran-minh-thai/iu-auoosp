# Datasets

Every dataset the study uses is in this directory. Nothing has to be fetched to
run an experiment; `pull.sh` remains for rebuilding a tree from its upstream
source, not for making the experiments runnable.

Each tree carries `manifest.sha256` listing the sha256 of every data file. The
manifests cover data only -- never the scripts beside them, because a manifest
that breaks on every code edit stops being read, and these exist to answer one
question: did the data change?

## What is here

| tree | databases | files | manifest | size | what it is |
|---|---|---|---|---|---|
| `nettree/` | 87 | 340 | 338 | 7.5 MB | genome databases with measured quantity |
| `tierD/` | 266 | 555 | 552 | 146 MB | generated probe families |
| `tierB/` | 8 | 27 | 24 | 39 MB | transaction databases converted from SPMF |
| `uci/` | 1 | 4 | 3 | 5.5 MB | Online Retail with recovered quantities |
| `coverage/` | -- | 44 | 36 | 18 MB | raw depth tracks and the scripts that build genome sets from them |
| `maue/` | 7 | 30 | 28 | 240 KB | the baseline authors' own datasets, converted unchanged |
| this directory | 21 | -- | -- | -- | the databases the manuscript reports on, whitelisted by name |

## File format

Each dataset is two files. `<name>.seq` holds one sequence per line, each
position written `item:quantity`. `<name>.util` holds one `item unit_profit` pair
per line after a header. Some trees add `<name>.charmap` for the original symbol
of each item id, and `<name>.quantity.json` recording how the quantities were
produced.

## Which of these can be regenerated

`coverage/` holds the tracks and the scripts, so the genome sets built from them
can be rebuilt and checked.

`tierD/` cannot. Twenty of its 266 databases carry a sidecar naming the quantity
protocol, the seed, and the parameters, and every figure in those sidecars checks
out against the data -- and the files still cannot be reproduced, because the
sidecar describes the quantity stream and not the items: no alphabet, no sequence
count or length, no seed. Fifty-six seeding conventions were tried against the
first eight items of one file and none matched. The remaining 246 databases carry
no provenance at all. Those bytes are storage, not derivation, which is why they
are committed rather than scripted.

New data of that family should be made with `generate_two_point` in
`tools/datagen.py`, whose spec records the item parameters as well and whose
check regenerates twice and compares bytes rather than statistics.
