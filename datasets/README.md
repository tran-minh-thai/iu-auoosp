# Datasets

This directory is empty in the repository. Fetch the data with:

    bash datasets/pull.sh

The datasets live in a repository shared across HUSPM projects:
<https://github.com/tran-minh-thai/huspm-datasets>.

## File format

Each dataset is two files.

`<name>.seq` — one sequence per line, one token per position, each token
`item:quantity`:

    3:4 1:2 1:5 4:1
    2:5 4:5 4:2 1:3

`<name>.util` — two columns, `item unit_profit`; lines starting with `#` are
comments:

    # item unit_profit
    1 10
    2 20

Keeping the two apart mirrors the model: external utility is a property of an *item*,
internal utility a property of a *position*.

The loader performs no reordering, shuffling or sampling. Every measure in this
problem is defined over positions, so any transformation that touches order changes
the problem being measured. Taking a subset for the scalability experiment therefore
keeps whole sequences in file order.

## Where each dataset comes from

Three sources, fetched three different ways, because the terms differ.

| group | how to get it | quantity |
|---|---|---|
| retail and genome databases prepared for these studies | `bash datasets/pull.sh` | measured |
| MAUE-Miner's own databases (SDB2 to SDB8) | `bash datasets/fetch_upstream.sh` | the authors' own, unchanged |
| everything else in the shared release | `bash datasets/pull.sh` | see the release notes |

### MAUE-Miner datasets are fetched, not redistributed

`datasets/fetch_upstream.sh` downloads SDB2 to SDB8 from
<https://github.com/wuc567/Pattern-Mining/tree/master/MAUE-Miner>, the repository
accompanying:

> Dong, Z., Liu, J., Wu, Y. *Mining one-off high average utility episodes for
> process event logs.* Future Generation Computer Systems, 2025.

That repository carries no licence file, so the data is not copied into this one.
Cite the paper above if you use it.

Each dataset is a pair: `SDBn.txt` holds one event character per position and
`SDBn_NoExt.txt` one utility digit per position, so the two files must agree line
by line. The script checks exactly that, rather than a recorded hash: a hash for
data we do not control would freeze against any upstream correction, and the
structural property is what the comparison actually depends on. The checksums of
whatever was fetched are written to `upstream/maue/SHA256SUMS`; record them
alongside any result measured on that data.

In this model the utility is entirely per position, so the conversion sets the
external utility of every item to one. The project's average utility then reduces
to the authors' own measure, and the two differ in exactly one thing: whether the
occurrence set is the traversal's output or a maximum-weight selection.

### Real-quantity retail data

`ONLINE_RETAIL_II_QTY` is built from UCI Online Retail II with the **measured**
`Quantity` column as the internal utility. The copy that circulates in this
literature replaced that column with values drawn uniformly from 1 to 6, which is
visible in its distribution and cannot be retail demand. Rebuild it with:

    python3 tools/build_online_retail_qty.py \
        --source online_retail_II.xlsx --out-dir datasets

The role assignment it uses — which column becomes the sequence, the order, the
item, the internal and external utility — is documented at the top of that script.
It is a design decision and can be wrong, so it is stated rather than buried.
