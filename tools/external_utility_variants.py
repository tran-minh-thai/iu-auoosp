# SPDX-License-Identifier: MIT
"""Build variants of a quantitative database that differ only in the external utility.

Two variant kinds, both written in the internal format (``item:quantity`` per
position, ``item unit_profit`` per item):

``recover``
    Pretend only the products u(x)*q were published, and split them again the way
    ``spmf_to_internal.py`` does: the recovered utility of an item is the gcd of its
    observed products, and the recovered quantity is product / recovered utility.
    Every product is preserved, so any ranking that uses quantity and utility
    together is unchanged; only the split moves. The split is exact for an item
    exactly when the gcd of its quantities is 1.

``weights``
    Keep the sequence file as it is and replace the external utility by another
    assignment. Used for the four-letter genomic databases, where the utilities are
    drawn rather than measured.

The tool also checks itself: after building a ``recover`` variant it re-multiplies
every position and compares with the source (a mismatch aborts), and
``--self-test`` injects a corrupted quantity to show that the check fires.
"""

from __future__ import annotations

import argparse
import json
import math
import random
import sys
from pathlib import Path


def read_sequences(path: Path) -> list[list[tuple[str, str]]]:
    sequences = []
    for line in Path(path).read_text().splitlines():
        tokens = line.split()
        if tokens:
            row = []
            for token in tokens:
                item, quantity = token.rsplit(":", 1)
                row.append((item, quantity))   # kept as text: some databases hold decimals
            sequences.append(row)
    return sequences


def read_utilities(path: Path) -> dict[str, int]:
    utilities = {}
    for line in Path(path).read_text().splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        item, value = line.split()
        utilities[item] = int(value)
    return utilities


def write_variant(directory: Path, name: str, sequences, utilities: dict[str, int]) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    with (directory / f"{name}.seq").open("w") as handle:
        for row in sequences:
            handle.write(" ".join(f"{item}:{quantity}" for item, quantity in row) + "\n")
    with (directory / f"{name}.util").open("w") as handle:
        handle.write("# item unit_profit\n")
        for item in sorted(utilities, key=lambda x: (len(x), x)):
            handle.write(f"{item} {utilities[item]}\n")


def recover(sequences, utilities: dict[str, int]):
    """Split products again by gcd. Returns (new sequences, new utilities, report)."""
    sequences = [[(item, int(quantity)) for item, quantity in row] for row in sequences]
    divisor: dict[str, int] = {}
    for row in sequences:
        for item, quantity in row:
            product = utilities[item] * quantity
            divisor[item] = math.gcd(divisor.get(item, 0), product)
    new_sequences = []
    for row in sequences:
        new_row = []
        for item, quantity in row:
            product = utilities[item] * quantity
            assert product % divisor[item] == 0
            new_row.append((item, product // divisor[item]))
        new_sequences.append(new_row)
    check_products(sequences, utilities, new_sequences, divisor)
    exact = sum(1 for item, value in divisor.items() if value == utilities[item])
    changed_positions = sum(1 for old, new in zip(sequences, new_sequences)
                            for a, b in zip(old, new) if a[1] != b[1])
    positions = sum(len(row) for row in sequences)
    report = {
        "items": len(divisor),
        "items_exact_split": exact,
        "items_exact_share": exact / len(divisor),
        "positions": positions,
        "positions_with_changed_quantity": changed_positions,
        "positions_changed_share": changed_positions / positions,
    }
    return new_sequences, dict(divisor), report


def check_products(old_sequences, old_utilities, new_sequences, new_utilities) -> int:
    """Re-multiply every position; abort on the first product that differs."""
    compared = 0
    if len(old_sequences) != len(new_sequences):
        raise SystemExit("variant has a different number of sequences")
    for old_row, new_row in zip(old_sequences, new_sequences):
        if len(old_row) != len(new_row):
            raise SystemExit("variant has a different sequence length")
        for (item, quantity), (new_item, new_quantity) in zip(old_row, new_row):
            if item != new_item or (old_utilities[item] * quantity
                                    != new_utilities[item] * new_quantity):
                raise SystemExit(f"product changed at item {item}: "
                                 f"{old_utilities[item]}*{quantity} vs "
                                 f"{new_utilities[new_item]}*{new_quantity}")
            compared += 1
    return compared


def draw_weights(items: list[str], seed: int, low: int = 1, high: int = 10) -> dict[str, int]:
    rng = random.Random(seed)
    return {item: rng.randint(low, high) for item in items}


def self_test() -> None:
    sequences = [[("1", 2), ("2", 3), ("1", 4)], [("2", 5), ("1", 2)]]
    utilities = {"1": 3, "2": 5}
    new_sequences, new_utilities, report = recover(sequences, utilities)
    # Item 1 has quantities 2, 4, 2 (gcd 2): recovered utility 6, not 3.
    assert new_utilities["1"] == 6 and report["items_exact_split"] == 1, (new_utilities, report)
    assert check_products(sequences, utilities, new_sequences, new_utilities) == 5
    assert new_utilities["2"] == 5
    corrupted = [list(row) for row in new_sequences]
    corrupted[0][0] = (corrupted[0][0][0], corrupted[0][0][1] + 1)
    try:
        check_products(sequences, utilities, corrupted, new_utilities)
    except SystemExit:
        print("self-test ok: product check fires on an injected change")
        return
    raise AssertionError("the product check did not fire on a corrupted quantity")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--sequences", type=Path)
    parser.add_argument("--utilities", type=Path)
    parser.add_argument("--name", help="database name, used for the output file names")
    parser.add_argument("--out", type=Path)
    parser.add_argument("--mode", choices=["recover", "weights"])
    parser.add_argument("--weight-seeds", default="1,2,3",
                        help="weights mode: seeds of the random draws (1..10 per item)")
    parser.add_argument("--equal-weights", action="store_true",
                        help="weights mode: also write the all-ones assignment")
    args = parser.parse_args(argv)
    if args.self_test:
        self_test()
        return 0
    if not (args.sequences and args.utilities and args.name and args.out and args.mode):
        parser.error("--sequences --utilities --name --out --mode are required")
    sequences = read_sequences(args.sequences)
    utilities = read_utilities(args.utilities)
    if args.mode == "recover":
        new_sequences, new_utilities, report = recover(sequences, utilities)
        write_variant(args.out / "recovered", args.name, new_sequences, new_utilities)
        (args.out / "recovered" / f"{args.name}.recovery.json").write_text(
            json.dumps(report, indent=2) + "\n")
        print(json.dumps({args.name: report}))
    else:
        items = sorted(utilities, key=lambda x: (len(x), x))
        written = {}
        for seed in [int(s) for s in args.weight_seeds.split(",") if s.strip()]:
            weights = draw_weights(items, seed)
            write_variant(args.out / f"weights_seed{seed}", args.name, sequences, weights)
            written[f"weights_seed{seed}"] = [weights[i] for i in items]
        if args.equal_weights:
            write_variant(args.out / "weights_equal", args.name, sequences,
                          {i: 1 for i in items})
            written["weights_equal"] = [1 for _ in items]
        print(json.dumps({args.name: written}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
