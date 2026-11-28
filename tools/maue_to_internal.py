#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Convert the MAUE-Miner authors' two-file databases into this project's format.

Their data is fetched, never redistributed, so it arrives in their layout and has
to be converted before our miner can read the same bytes their miner reads:

    <NAME>.txt        one sequence per line, one character per position
    <NAME>_NoExt.txt  one line per sequence, one digit per position

and this project reads

    <NAME>.seq   item:quantity, whitespace separated, one sequence per line
    <NAME>.util  item unit_profit

Two decisions are recorded here rather than left to a reader to infer.

Items are numbered **in order of first appearance** across the file, which is
what makes the mapping reproducible: any other order (sorted, by frequency)
would still be correct as a relabelling but would produce different files from
the same input, and the dataset hash recorded with every run would then depend
on which day the converter was written.

External utility is **1 for every item**. Their model puts utility on positions,
not on items, so any other value would add a weighting their model does not have
and the comparison would no longer be on their terms.
"""

import argparse
import os
import sys


def convert(sequence_path, utility_path, out_seq, out_util, out_charmap):
    with open(sequence_path) as handle:
        sequence_lines = [line.strip() for line in handle if line.strip()]
    with open(utility_path) as handle:
        quantity_lines = [line.strip() for line in handle if line.strip()]

    if len(sequence_lines) != len(quantity_lines):
        raise SystemExit(
            f"{os.path.basename(sequence_path)} has {len(sequence_lines)} sequences "
            f"but {os.path.basename(utility_path)} has {len(quantity_lines)}. Their "
            f"reader pairs them by position and would misalign silently, so this "
            f"refuses rather than writing a file that looks fine.")

    codes = {}
    rows = []
    for index, (items, quantities) in enumerate(zip(sequence_lines, quantity_lines)):
        if len(items) != len(quantities):
            raise SystemExit(
                f"sequence {index + 1} has {len(items)} positions but "
                f"{len(quantities)} quantities")
        tokens = []
        for character, digit in zip(items, quantities):
            if character not in codes:
                codes[character] = len(codes) + 1
            tokens.append(f"{codes[character]}:{digit}")
        rows.append(" ".join(tokens))

    with open(out_seq, "w") as handle:
        handle.write("\n".join(rows) + "\n")
    with open(out_util, "w") as handle:
        handle.write("# item unit_profit\n")
        handle.write("# 1 for every item: their utility is per position, not per item, so any\n")
        handle.write("# other value would add a weighting their model does not have.\n")
        for code in sorted(codes.values()):
            handle.write(f"{code} 1\n")
    if out_charmap:
        with open(out_charmap, "w") as handle:
            handle.write("# character item\n")
            for character, code in sorted(codes.items(), key=lambda kv: kv[1]):
                handle.write(f"{character} {code}\n")
    return len(rows), sum(len(r.split()) for r in rows), len(codes)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", required=True,
                        help="directory holding <NAME>.txt and <NAME>_NoExt.txt")
    parser.add_argument("--out", default=None,
                        help="where to write .seq and .util (default: --dir)")
    options = parser.parse_args(argv[1:])
    out_dir = options.out or options.dir
    os.makedirs(out_dir, exist_ok=True)

    names = sorted(
        f[:-4] for f in os.listdir(options.dir)
        if f.endswith(".txt") and not f.endswith("_NoExt.txt"))
    if not names:
        print(f"no <NAME>.txt under {options.dir}; nothing to convert", file=sys.stderr)
        return 1

    converted = 0
    for name in names:
        sequences = os.path.join(options.dir, f"{name}.txt")
        quantities = os.path.join(options.dir, f"{name}_NoExt.txt")
        if not os.path.exists(quantities):
            print(f"  {name}: no {name}_NoExt.txt, skipped")
            continue
        rows, positions, alphabet = convert(
            sequences, quantities,
            os.path.join(out_dir, f"{name}.seq"),
            os.path.join(out_dir, f"{name}.util"),
            os.path.join(out_dir, f"{name}.charmap"))
        converted += 1
        print(f"  {name}: {rows} sequences, {positions} positions, alphabet {alphabet}")
    print(f"converted {converted} of {len(names)} databases into {out_dir}")
    return 0 if converted else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
