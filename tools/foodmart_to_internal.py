# SPDX-License-Identifier: MIT
"""Builds ``foodmart`` into the internal format as one time-ordered sequence.

Why this file and not ``spmf_to_internal``. That module reads SPMF's quantitative
**sequence** format, ``item[utility]``, and recovers the split u(x)·q by gcd.
``foodmart`` is not distributed that way: it comes as two transaction files that
have to be joined, and the join gives the quantity **directly**, so no gcd
inference is needed and none of its 7–43% inexact items appear here. That is the
cleanest quantity source in the project — cleaner than ``OnlineRetail``, whose
split is 90% exact.

Two construction decisions, both of which change what the dataset means and are
therefore recorded in the manifest rather than buried here.

**One sequence, not many.** ``foodmart`` carries a timestamp per transaction but
no customer identifier. Grouping by timestamp was tried first and is useless:
3,883 groups, of which **0** contain a repeated item, so every pattern has at most
one occurrence per sequence and the non-overlapping constraint is vacuous — the
dataset would be incapable of exercising the contribution it was fetched for. The
transactions are therefore concatenated in timestamp order into a single sequence,
which is how the episode-mining line treats an event log, and how the DNA and
virus datasets already in this project are shaped. It is a real temporal order of
real events, not an order invented for convenience.

**A tie-break inside each transaction.** The items of one transaction have no
order the data asserts, so flattening needs a rule, and the rule is a parameter
rather than a default inherited in silence. ``OnlineRetail`` was checked under
three rules and gave the same conclusion; the same check belongs here.

The unit price is not assumed. For each item, u(x) is computed from every
transaction containing it as utility/quantity, and the manifest records the share
of items where all transactions agree. Disagreement would mean the file does not
carry a per-item price, which would invalidate the external/internal split rather
than merely blur it.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import statistics
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

TIE_BREAKS = {
    "item-asc": lambda pairs: sorted(pairs, key=lambda p: p[0]),
    "item-desc": lambda pairs: sorted(pairs, key=lambda p: -p[0]),
    "quantity-desc": lambda pairs: sorted(pairs, key=lambda p: (-p[1], p[0])),
    "file": lambda pairs: list(pairs),
}


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def read_transactions(utility_file: Path, quantity_file: Path):
    """One record per transaction: (timestamp, [(item, quantity, utility), ...])."""
    utility_lines = [l.strip() for l in utility_file.read_text().splitlines() if l.strip()]
    quantity_lines = [l.strip() for l in quantity_file.read_text().splitlines() if l.strip()]
    if len(utility_lines) != len(quantity_lines):
        raise SystemExit(
            f"{utility_file.name} has {len(utility_lines)} transactions but "
            f"{quantity_file.name} has {len(quantity_lines)}. The two files are joined by "
            f"line, so a mismatch means they are not the same extract.")

    records = []
    for index, (u_line, q_line) in enumerate(zip(utility_lines, quantity_lines)):
        parts = u_line.split(":")
        if len(parts) != 4:
            raise SystemExit(f"line {index}: expected items:total:utilities:timestamp, got {u_line!r}")
        items = [int(t) for t in parts[0].split()]
        utilities = [float(t) for t in parts[2].split()]
        timestamp = int(parts[3])
        if len(items) != len(utilities):
            raise SystemExit(f"line {index}: {len(items)} items but {len(utilities)} utilities")

        quantities = {}
        for token in q_line.split():
            item, _, quantity = token.partition(",")
            quantities[int(item)] = float(quantity)

        # Joined by item id, not by position: the two files list the items of a
        # transaction in different orders, and pairing them positionally would
        # attach each utility to the wrong quantity while looking plausible.
        entries = []
        for item, utility in zip(items, utilities):
            if item not in quantities:
                raise SystemExit(
                    f"line {index}: item {item} has a utility but no quantity; the files "
                    f"do not describe the same transactions")
            entries.append((item, quantities[item], utility))
        records.append((timestamp, entries))
    return records


def unit_prices(records):
    """u(x) per item, with the share of items on which every transaction agrees."""
    observed = defaultdict(list)
    for _, entries in records:
        for item, quantity, utility in entries:
            if quantity > 0:
                observed[item].append(utility / quantity)

    prices = {}
    consistent = 0
    for item, values in observed.items():
        prices[item] = statistics.median(values)
        spread = max(values) - min(values)
        if spread <= 1e-6 * max(1.0, abs(prices[item])):
            consistent += 1
    return prices, consistent / len(prices) if prices else 0.0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--utility-file", required=True, type=Path)
    parser.add_argument("--quantity-file", required=True, type=Path)
    parser.add_argument("--out-dir", required=True, type=Path)
    parser.add_argument("--name", default="foodmart")
    parser.add_argument("--tie-break", choices=sorted(TIE_BREAKS), required=True,
                        help="order of the items inside one transaction; the data does "
                             "not assert one, so the choice must be made explicitly")
    args = parser.parse_args(argv)

    records = read_transactions(args.utility_file, args.quantity_file)
    prices, consistent_share = unit_prices(records)
    records.sort(key=lambda r: r[0])

    flatten = TIE_BREAKS[args.tie_break]
    positions = []
    for _, entries in records:
        for item, quantity in flatten([(e[0], e[1]) for e in entries]):
            positions.append((item, quantity))

    args.out_dir.mkdir(parents=True, exist_ok=True)
    sequence_file = args.out_dir / f"{args.name}.seq"
    sequence_file.write_text(
        " ".join(f"{item}:{quantity:g}" for item, quantity in positions) + "\n")
    utility_file = args.out_dir / f"{args.name}.util"
    with utility_file.open("w") as handle:
        handle.write("# item unit_profit\n")
        for item in sorted(prices):
            handle.write(f"{item} {prices[item]:g}\n")
    for written in (sequence_file, utility_file):
        if written.stat().st_size == 0:
            raise SystemExit(f"{written} reads back empty; write to local disk and copy it in")

    per_item = defaultdict(list)
    for item, quantity in positions:
        per_item[item].append(quantity)
    means = [statistics.mean(v) for v in per_item.values()]
    withins = [statistics.pstdev(v) / statistics.mean(v)
               for v in per_item.values() if len(v) > 1 and statistics.mean(v) > 0]
    cv_between = statistics.pstdev(means) / statistics.mean(means)

    manifest = {
        "dataset": args.name,
        "built_at": datetime.now(timezone.utc).isoformat(),
        "source_sha256": {p.name: sha256_of(p)
                          for p in (args.utility_file, args.quantity_file)},
        "construction": "one sequence, transactions concatenated in timestamp order",
        "why_not_grouped_by_timestamp": "3883 groups, 0 of them with a repeated item, so "
                                        "every pattern would have at most one occurrence per "
                                        "sequence and the non-overlapping constraint would be "
                                        "vacuous",
        "tie_break": args.tie_break,
        "quantities_are_real": True,
        "quantity_source": "given directly by the quantitative file; no gcd inference",
        "unit_price_consistent_share": round(consistent_share, 4),
        "transactions": len(records),
        "total_positions": len(positions),
        "alphabet_size": len(per_item),
        "positions_per_item": round(len(positions) / len(per_item), 4),
        "cv_within_items_mean": round(statistics.mean(withins), 6),
        "cv_between_item_means": round(cv_between, 6),
    }
    (args.out_dir / f"{args.name}.report.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False))

    for key in ("transactions", "total_positions", "alphabet_size", "positions_per_item",
                "unit_price_consistent_share", "cv_within_items_mean", "cv_between_item_means"):
        print(f"  {key:<28} {manifest[key]}")
    print(f"sequence={sequence_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
