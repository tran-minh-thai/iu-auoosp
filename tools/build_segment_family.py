#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Build a family that varies sequence length while holding everything else fixed.

The configuration criterion has one axis it cannot identify. Every small-alphabet
database in the catalogue is also one very long sequence, so when the matching
fast path costs 13.78x on COV_ivtcov, three explanations fit equally well: the
alphabet is four symbols, the sequences are tens of thousands of positions long,
or there is exactly one of them. No database in the catalogue sits off that
diagonal, and hunting for one is the slow way to settle it.

The fast way is to build the off-diagonal case rather than find it. Cutting one
database into k segments changes the sequence count and the mean length and
changes nothing else: same alphabet, same positions, same quantities, same
measured source. If the cost of an arm tracks the segmentation, it is driven by
length or by count; if it does not move, it is driven by the alphabet.

What this is and is not. It is a controlled variation, and it identifies which
property an arm responds to. It is NOT a new database and must never be counted
as one: the segments come from a single record, so they carry no new evidence
about the model, and a table that lists them beside independent sources would
overstate its own coverage. The segments are also arbitrary cuts of a genome
rather than natural units, which is fine for asking what the algorithm responds
to and wrong for asking what the measure means.
"""

import argparse
import os
import sys


def build(source_seq, source_util, out_dir, name, segments):
    with open(source_seq) as handle:
        tokens = handle.read().split()
    if not tokens:
        raise SystemExit(f"{source_seq} is empty")
    total = len(tokens)
    if segments > total:
        raise SystemExit(f"cannot cut {total} positions into {segments} segments")

    # Even segments, remainder spread over the first few, so no segment is a
    # stub: a short tail would vary the length distribution as well as its mean.
    base, extra = divmod(total, segments)
    rows, start = [], 0
    for i in range(segments):
        size = base + (1 if i < extra else 0)
        rows.append(" ".join(tokens[start:start + size]))
        start += size
    assert start == total, "segmentation lost positions"

    target = os.path.join(out_dir, f"{name}.seq")
    with open(target, "w") as handle:
        handle.write("\n".join(rows) + "\n")
    with open(source_util) as src, open(os.path.join(out_dir, f"{name}.util"), "w") as dst:
        dst.write(src.read())
    lengths = [len(r.split()) for r in rows]
    alphabet = {t.split(":")[0] for t in tokens}
    return {
        "name": name, "sequences": len(rows), "positions": total,
        "mean_length": total / len(rows), "min_length": min(lengths),
        "max_length": max(lengths), "alphabet": len(alphabet),
    }


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sequences", required=True)
    parser.add_argument("--utilities", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--prefix", default="COVSEG")
    parser.add_argument("--segments", type=int, nargs="+", default=[1, 10, 100, 1000])
    options = parser.parse_args(argv[1:])
    os.makedirs(options.out, exist_ok=True)

    built = []
    for k in options.segments:
        built.append(build(options.sequences, options.utilities, options.out,
                           f"{options.prefix}{k}", k))

    print(f"{'database':<16}{'#seq':>7}{'#pos':>10}{'meanLen':>10}"
          f"{'minLen':>9}{'maxLen':>9}{'|alphabet|':>12}")
    for row in built:
        print(f"{row['name']:<16}{row['sequences']:>7}{row['positions']:>10}"
              f"{row['mean_length']:>10.1f}{row['min_length']:>9}"
              f"{row['max_length']:>9}{row['alphabet']:>12}")

    # The point of the family is that exactly two columns move. Say so, and fail
    # if they do not, rather than leaving a reader to check by eye.
    positions = {row["positions"] for row in built}
    alphabets = {row["alphabet"] for row in built}
    lengths = {round(row["mean_length"], 3) for row in built}
    print()
    print(f"held fixed : positions {sorted(positions)}, alphabet {sorted(alphabets)}")
    print(f"varied     : mean length over {len(lengths)} distinct values")
    if len(positions) != 1 or len(alphabets) != 1:
        print("FAIL: the family changed something it was supposed to hold fixed",
              file=sys.stderr)
        return 1
    if len(lengths) != len(built):
        print("FAIL: two members share a mean length; the axis does not vary",
              file=sys.stderr)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
