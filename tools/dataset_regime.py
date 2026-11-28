# SPDX-License-Identifier: MIT
"""Decide, before any mining run, whether a dataset can exhibit the contribution.

The measure of this problem separates from plain counting only when two
occurrences of the same pattern compete for a position. Competition requires an
item to appear more than once inside one sequence: if every item occurs at most
once per sequence, no two occurrences can share a position, the non-overlapping
condition is vacuous, weighted selection coincides with counting, and greedy is
optimal. A dataset of that shape cannot show the difference between the methods
no matter which gap and span are chosen, so running the full suite on it and
reporting a null result would measure the data rather than the algorithm.

This module computes the structural indicators cheaply, from the sequences alone,
with no mining and no parameters. Two numbers matter:

``repeated_position_ratio``
    share of positions whose item appears again in the same sequence. Zero means
    the problem degenerates by construction.

``same_item_pairs_per_sequence``
    expected number of position pairs competing for the same item, summed over
    items and averaged over sequences. This is the quantity the occurrence
    conflict density is driven by.

Measured on 2026-08-07 over the reusable benchmark files:

===================  =====================  ==========================
dataset              repeated positions     same-item pairs / sequence
===================  =====================  ==========================
sign                 0.0 %                  0.0
bms                  0.0 %                  0.0
kosarak10k           0.0 %                  0.0
fifa                 7.0 %                  7.1
bible                29.1 %                 6.4
DNA1 (Nettree line)  100.0 %                4 663 883
baby (Nettree line)  98.5 %                 340.8
===================  =====================  ==========================

The reading is unambiguous. The USpan and TKUS benchmark suite is built from
large alphabets and short sequences, so items essentially never repeat inside a
sequence; three of the five have no repetition at all. The non-overlapping line
grew out of biological sequences with four-letter alphabets, where the opposite
holds. The two literatures use datasets of opposite shape, and a paper that
joins the two lines has to say which of its claims each family can support.
"""

from __future__ import annotations

import argparse
import json
import statistics
from collections import Counter
from pathlib import Path

#: Below this share of repeated positions the non-overlapping condition cannot
#: bind often enough for the weighted problem to differ from counting. It is a
#: screening threshold for choosing datasets, not a result.
DEGENERATE_REPEAT_RATIO = 0.01


def read_internal(path: Path) -> list[list[str]]:
    """Reads the internal ``item:quantity`` format."""
    sequences = []
    for line in path.read_text().splitlines():
        tokens = line.split()
        if tokens:
            sequences.append([t.split(":")[0] for t in tokens])
    return sequences


def read_characters(path: Path) -> list[list[str]]:
    """Reads the bare character format used by the non-overlapping line."""
    return [list(line.strip()) for line in path.read_text().splitlines() if line.strip()]


def describe(name: str, sequences: list[list[str]]) -> dict:
    alphabet: set[str] = set()
    lengths, repeats = [], []
    repeated_positions = 0
    total_positions = 0

    for sequence in sequences:
        lengths.append(len(sequence))
        alphabet.update(sequence)
        counts = Counter(sequence)
        for count in counts.values():
            repeats.append(count)
            if count > 1:
                repeated_positions += count
        total_positions += len(sequence)

    repeated_ratio = repeated_positions / total_positions if total_positions else 0.0
    pairs_per_sequence = (
        sum(c * (c - 1) / 2 for c in repeats) / len(sequences) if sequences else 0.0)

    return {
        "dataset": name,
        "sequences": len(sequences),
        "avg_length": statistics.mean(lengths) if lengths else 0.0,
        "alphabet_size": len(alphabet),
        "total_positions": total_positions,
        "repeated_position_ratio": repeated_ratio,
        "same_item_pairs_per_sequence": pairs_per_sequence,
        "can_exhibit_contribution": repeated_ratio >= DEGENERATE_REPEAT_RATIO,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="+", type=Path)
    parser.add_argument("--characters", action="store_true",
                        help="inputs are bare character sequences rather than item:quantity")
    parser.add_argument("--json", type=Path, default=None)
    args = parser.parse_args()

    rows = []
    header = (f"{'dataset':<20}{'seqs':>9}{'avg len':>10}{'|alphabet|':>12}"
              f"{'repeated pos':>14}{'pairs/seq':>13}  verdict")
    print(header)
    print("-" * len(header))
    for path in args.files:
        sequences = read_characters(path) if args.characters else read_internal(path)
        row = describe(path.stem, sequences)
        rows.append(row)
        verdict = ("usable for the mechanism" if row["can_exhibit_contribution"]
                   else "DEGENERATE - cannot separate weighted selection from counting")
        print(f"{row['dataset']:<20}{row['sequences']:>9}{row['avg_length']:>10.1f}"
              f"{row['alphabet_size']:>12}{100 * row['repeated_position_ratio']:>13.1f}%"
              f"{row['same_item_pairs_per_sequence']:>13.1f}  {verdict}")

    if args.json:
        args.json.write_text(json.dumps(rows, indent=2) + "\n")


if __name__ == "__main__":
    main()
