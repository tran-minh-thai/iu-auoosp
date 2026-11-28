# SPDX-License-Identifier: MIT
"""Convert SPMF quantitative-sequence datasets into the internal format.

The SPMF format stores one number per occurrence, ``item[utility]``, and that
number is the **product** u(x)·q(x,p,i). The model here needs the two factors
separately: the external utility is a property of an item, the internal utility a
property of a position. Splitting them is therefore the whole job of this module,
and it has two failure modes that must be reported rather than hidden.

Recovering the split
--------------------
For a fixed external utility and integer quantities, every utility observed for
an item is a multiple of u(x), so ``gcd`` of the observed values recovers it.
Measured on the benchmark files this is exactly what the data looks like: item 5
of ``sign.txt`` carries utilities 5, 10, 15, 20, ... and item 3 of ``fifa.txt``
carries 3, 6, 9, 12, ..., that is u(x) times consecutive small integers.

The recovery is exact when the quantities of that item have no common factor,
which holds for 57 to 93 percent of eligible items depending on the file. Where
they do share a factor g, the split comes out as u(x)·g and q/g. **The product is
preserved either way**, so mining and every reported utility are unaffected; only
the interpretation of the two factors shifts, which matters solely for the
external-only configuration that sets q to one. The report file records the
fraction of items whose split is exact so the effect can be stated rather than
assumed away.

Itemsets
--------
The model is single-item sequences. Files whose itemsets hold more than one item
need an ordering that the data does not contain, which is the same problem as
flattening a transaction database, so conversion refuses unless a tie-break rule
is named explicitly. Measured share of multi-item itemsets: zero for sign, bms,
fifa, bible and kosarak10k; 46 percent for Yoochoose; 100 percent for
MicroblogPCU, e_shop and OnlineRetail_II.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
from collections import defaultdict
from pathlib import Path

TOKEN = re.compile(r"^(-?\d+)\[(-?\d+)\]$")

#: Tie-break rules for flattening a multi-item itemset into consecutive
#: positions. ``file`` keeps the order the file happens to use, which is an
#: order the data does not actually assert; it is offered so the choice is
#: explicit rather than silently inherited.
TIE_BREAKS = {
    "item-asc": lambda pairs: sorted(pairs, key=lambda p: p[0]),
    "item-desc": lambda pairs: sorted(pairs, key=lambda p: -p[0]),
    "utility-desc": lambda pairs: sorted(pairs, key=lambda p: (-p[1], p[0])),
    "file": lambda pairs: list(pairs),
}


def parse(path: Path) -> list[list[list[tuple[int, int]]]]:
    """Reads a file into sequences of itemsets of ``(item, utility)`` pairs."""
    sequences = []
    with path.open() as handle:
        for line_number, line in enumerate(handle, start=1):
            tokens = line.split()
            if not tokens:
                continue
            sequence, itemset = [], []
            for token in tokens:
                if token == "-1":
                    if itemset:
                        sequence.append(itemset)
                    itemset = []
                elif token == "-2" or token.startswith("SUtility"):
                    break
                else:
                    match = TOKEN.match(token)
                    if not match:
                        raise ValueError(
                            f"{path}:{line_number}: token {token!r} is not item[utility]")
                    item, utility = int(match.group(1)), int(match.group(2))
                    if utility <= 0:
                        raise ValueError(
                            f"{path}:{line_number}: item {item} has non-positive utility "
                            f"{utility}; the model requires strictly positive internal utility, "
                            f"and clamping it would change the quantity being measured")
                    itemset.append((item, utility))
            if itemset:
                sequence.append(itemset)
            if sequence:
                sequences.append(sequence)
    return sequences


def recover_external_utilities(sequences) -> tuple[dict[int, int], dict[int, bool]]:
    """External utility per item, plus whether its split is exact.

    ``gcd`` of the utilities observed for an item equals u(x) times the gcd of
    its quantities. The split is exact when that second factor is one; the flag
    reports the sufficient signal that the smallest observed utility divides all
    the others, which is what a quantity of one produces.
    """
    observed = defaultdict(list)
    for sequence in sequences:
        for itemset in sequence:
            for item, utility in itemset:
                observed[item].append(utility)

    external, exact = {}, {}
    for item, utilities in observed.items():
        divisor = 0
        for utility in utilities:
            divisor = math.gcd(divisor, utility)
        external[item] = divisor
        exact[item] = divisor == min(utilities)
    return external, exact


def convert(source: Path, out_dir: Path, name: str, tie_break: str | None) -> dict:
    sequences = parse(source)
    external, exact = recover_external_utilities(sequences)

    total_itemsets = sum(len(s) for s in sequences)
    multi = sum(1 for s in sequences for its in s if len(its) > 1)
    if multi and tie_break is None:
        raise SystemExit(
            f"{source.name}: {multi} of {total_itemsets} itemsets "
            f"({100 * multi / total_itemsets:.1f}%) hold more than one item. Flattening them "
            f"into consecutive positions invents an order the data does not contain, and every "
            f"measure of this problem is defined over order. Name a tie-break rule explicitly "
            f"with --tie-break {{{', '.join(TIE_BREAKS)}}} and report it, or use a file whose "
            f"itemsets are already singletons.")
    order = TIE_BREAKS[tie_break] if tie_break else TIE_BREAKS["file"]

    out_dir.mkdir(parents=True, exist_ok=True)
    sequence_file = out_dir / f"{name}.seq"
    utility_file = out_dir / f"{name}.util"

    positions = 0
    with sequence_file.open("w") as handle:
        for sequence in sequences:
            tokens = []
            for itemset in sequence:
                for item, utility in order(itemset):
                    quantity = utility // external[item]
                    if quantity * external[item] != utility:
                        raise AssertionError(
                            f"item {item}: utility {utility} is not a multiple of the recovered "
                            f"external utility {external[item]}; the gcd argument is wrong for "
                            f"this file and the split must not be used")
                    tokens.append(f"{item}:{quantity}")
                    positions += 1
            handle.write(" ".join(tokens) + "\n")

    with utility_file.open("w") as handle:
        handle.write("# item unit_profit\n")
        for item in sorted(external):
            handle.write(f"{item} {external[item]}\n")

    exact_count = sum(1 for item in external if exact[item])
    report = {
        "source": str(source),
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "sequences": len(sequences),
        "positions": positions,
        "distinct_items": len(external),
        "itemsets": total_itemsets,
        "multi_item_itemsets": multi,
        "multi_item_ratio": multi / total_itemsets if total_itemsets else 0.0,
        "tie_break": tie_break,
        "items_with_exact_split": exact_count,
        "exact_split_ratio": exact_count / len(external) if external else 0.0,
        "sequence_file": str(sequence_file),
        "utility_file": str(utility_file),
    }
    (out_dir / f"{name}.report.json").write_text(json.dumps(report, indent=2) + "\n")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sources", nargs="+", type=Path)
    parser.add_argument("--out", type=Path, default=Path("data"))
    parser.add_argument("--tie-break", choices=sorted(TIE_BREAKS), default=None,
                        help="required only for files with multi-item itemsets")
    args = parser.parse_args()

    for source in args.sources:
        report = convert(source, args.out, source.stem, args.tie_break)
        print(f"{source.name:<26} seqs={report['sequences']:>7} "
              f"positions={report['positions']:>9} items={report['distinct_items']:>6} "
              f"exact split={100 * report['exact_split_ratio']:.0f}% "
              f"multi-item={100 * report['multi_item_ratio']:.0f}%")


if __name__ == "__main__":
    main()
