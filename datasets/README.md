# Datasets

The experiments read two kinds of data. The trees below are committed, so a clone
has them. The shared transactional databases are not: `pull.sh` fetches them from
<https://github.com/tran-minh-thai/huspm-datasets> into this directory, verifies
them against the manifest of that release, and git ignores the result.

Each committed tree carries `manifest.sha256` listing the sha256 of every data file.
The manifests cover data only -- never the scripts beside them, because a manifest
that breaks on every code edit stops being read, and these exist to answer one
question: did the data change?

## What is here

The numbers are measured from the committed files (`python3 tools/readme_tables.py`
regenerates this table):

<!-- generated:trees:begin -->
| tree | databases | files | manifest entries | size | what it is |
|---|---|---|---|---|---|
| `coverage/` | 0 | 44 | 36 | 19.2 MB | raw depth tracks and the scripts that build genome sets from them |
| `maue/` | 0 | 2 | 28 | 0.0 MB | checksums and build script only; fetch_upstream.sh downloads the MAUE-Miner data |
| `nettree/` | 85 | 333 | 330 | 6.6 MB | genome databases with measured quantity |
| `tierB/` | 8 | 27 | 24 | 40.6 MB | transaction databases converted from SPMF |
| `tierD/` | 260 | 543 | 540 | 151.0 MB | generated probe families |
| `uci/` | 1 | 4 | 3 | 5.8 MB | Online Retail with recovered quantities |
| this directory | 6 | 12 | -- | -- | committed databases whitelisted by name, plus the shared release `v1.2.1-measured-quantity` that `pull.sh` fetches and git ignores |
<!-- generated:trees:end -->

## File format

Each dataset is two files. `<name>.seq` holds one sequence per line, each
position written `item:quantity`. `<name>.util` holds one `item unit_profit` pair
per line after a header. Some trees add `<name>.charmap` for the original symbol
of each item id, and `<name>.quantity.json` recording how the quantities were
produced.

## Which of these can be regenerated

`coverage/` holds the raw tracks and the scripts, so the genome sets built from them
can be rebuilt and checked.

Four families under `tierD/` are rebuilt by generators in `tools/`, and each
reproduces the committed files byte for byte:

| family | generator |
|---|---|
| `tierD/alpha_axis/` | `python3 tools/gen_alphabet_axis.py` |
| `tierD/cvlen/` | `python3 tools/gen_cv_len_grid.py` |
| `tierD/cvlen_seeds/` | `python3 tools/gen_cv_len_seeds.py` |
| `tierD/tail_axis/` | `python3 tools/gen_tail_axis.py` |

The rest of `tierD/` has no generator here. Those bytes are storage, not derivation,
which is why they are committed rather than scripted. New data of that kind should
be made with `generate_two_point` in `tools/datagen.py`, whose spec records the item
parameters as well and whose check regenerates twice and compares bytes rather than
statistics.

`maue/` holds only the build script and the checksums of the converted MAUE-Miner
datasets: their repository publishes no licence, so `fetch_upstream.sh` downloads the
originals and converts them. Likewise `nettree/baby*` is built by
`python3 tools/build_baby.py` and checked against `nettree/baby.sha256`.
