#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Convert a shared-release database pair into the format this loader reads.

The two conventions carry the same model with different syntax, so this is a
syntax change and nothing more. Measured on the release files rather than assumed:

  <NAME>_seq.txt   item[q] -1 item[q] -1 ...    q is the internal utility, 1..10
  <NAME>_eui.txt   item:profit                  profit is the external utility

  <name>.seq       item:q item:q ...
  <name>.util      item profit

The bracketed value is the internal utility, not a product of the two factors.
That was checked before writing this: dividing it by the external utility of the
same item comes out whole for only 6 to 9 percent of positions, which rules out
a product, while the bracketed values themselves are confined to 1..10 with the
same distribution in every file of the collection.

The `-1` markers separate itemsets. Where every item sits in its own itemset,
dropping them yields one position per item and nothing is decided. Two databases
here do carry itemsets with several items, and flattening those invents an order
the data does not have. That order is therefore a declared choice, not a silent
step: `--itemset-order` records which rule was used, the count of itemsets it
affected goes into the report, and results on those two databases are only
comparable to others that state the same rule.
"""
import argparse
import pathlib
import re
import sys

TOKEN = re.compile(r"(\d+)\[(\d+)\]")


ITEMSET_ORDERS = {
    "item-asc": lambda tokens: sorted(tokens, key=lambda t: int(t[0])),
    "item-desc": lambda tokens: sorted(tokens, key=lambda t: -int(t[0])),
    "file": lambda tokens: tokens,
}


def convert(seq_source, eui_source, out_dir, name, itemset_order="item-asc"):
    external = {}
    for line in eui_source.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        item, profit = line.split(":")
        external[int(item)] = profit

    sequences = []
    multi_item_itemsets = 0
    for line in seq_source.read_text().splitlines():
        line = line.strip()
        if not line:
            continue
        positions = []
        for itemset in line.split("-1"):
            tokens = TOKEN.findall(itemset)
            if len(tokens) > 1:
                multi_item_itemsets += 1
                tokens = ITEMSET_ORDERS[itemset_order](tokens)
            positions.extend(tokens)
        if positions:
            sequences.append(positions)

    # newline="\n": in text mode Python on Windows writes "\r\n", so the
    # measurement machine got different bytes from the same release. The dataset
    # identity no longer depends on that (tools/dataset_digest.sh removes CRs),
    # but the files themselves should be the same on every machine.
    seq_path = out_dir / f"{name}.seq"
    with seq_path.open("w", encoding="utf-8", newline="\n") as handle:
        for positions in sequences:
            handle.write(" ".join(f"{item}:{quantity}" for item, quantity in positions))
            handle.write("\n")

    util_path = out_dir / f"{name}.util"
    with util_path.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write("# item unit_profit\n")
        for item in sorted(external):
            handle.write(f"{item} {external[item]}\n")

    used = {int(item) for positions in sequences for item, _ in positions}
    missing = used - set(external)
    positions_total = sum(len(p) for p in sequences)
    return {
        "sequences": len(sequences),
        "positions": positions_total,
        "items_used": len(used),
        "items_with_external": len(external),
        "items_without_external": len(missing),
        "multi_item_itemsets": multi_item_itemsets,
        "itemset_order": itemset_order,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", required=True, type=pathlib.Path,
                        help="directory holding <NAME>_seq.txt and <NAME>_eui.txt")
    parser.add_argument("--itemset-order", choices=sorted(ITEMSET_ORDERS),
                        default="item-asc",
                        help="order applied inside an itemset holding several items; "
                             "the data does not supply one, so this is a declared choice")
    parser.add_argument("--keep-source", action="store_true",
                        help="leave the release files in place after converting")
    args = parser.parse_args()

    pairs = sorted(args.dir.glob("*_seq.txt"))
    if not pairs:
        print(f"no *_seq.txt in {args.dir}", file=sys.stderr)
        return 1

    failures = 0
    for seq_source in pairs:
        name = seq_source.name[: -len("_seq.txt")]
        eui_source = args.dir / f"{name}_eui.txt"
        if not eui_source.exists():
            print(f"  {name:<24} FAILED  no {eui_source.name}", file=sys.stderr)
            failures += 1
            continue
        stats = convert(seq_source, eui_source, args.dir, name, args.itemset_order)
        note = ""
        if stats["items_without_external"]:
            note = f"  FAILED {stats['items_without_external']} items have no external utility"
            failures += 1
        if stats["multi_item_itemsets"]:
            note += (f"  {stats['multi_item_itemsets']:,} multi-item itemsets ordered "
                     f"by {args.itemset_order}")
        print(f"  {name:<24} {stats['sequences']:>7,} sequences  "
              f"{stats['positions']:>9,} positions  {stats['items_used']:>6,} items{note}")
        if not args.keep_source:
            seq_source.unlink()
            eui_source.unlink()

    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
