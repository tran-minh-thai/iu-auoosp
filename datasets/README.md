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
