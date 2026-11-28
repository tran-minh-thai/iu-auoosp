#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""SC48 - which measurable property of a database predicts which configuration to use.

The ablation says different things on different databases, and not by a little:
turning the upper bound off costs 6.63x on one database and nothing on another,
while the length-two matching fast path costs 13.78x on a database where the
bound costs nothing at all. Reported as a table that is the awkward kind of
result -- every reader asks which column applies to their data, and the table
cannot say.

It can, if the answer is a property of the data that is cheap to measure before
mining starts. This run tests that against the two campaigns already published:

  * it measures each database in one pass (alphabet size, sequence count,
    positions, mean and maximum sequence length),
  * it reads the measured cost of each ablation arm from the artifacts,
  * it ranks each property against each arm's cost and reports the association,
  * it states a rule, and counts the cells the rule gets right and wrong.

Two things this deliberately does not do. It does not fit a threshold: the
databases fall into two clusters on every axis, so any number between the
clusters would score identically and picking one would invent precision that is
not in the data. And it does not report a correlation without saying how many
databases stand behind it -- nine, in two clusters, is a separation, not a trend.
"""

import argparse
import csv
import glob
import json
import os
import statistics
import sys
from collections import defaultdict


def measure_database(path):
    """Everything here is one pass over the file, before any mining."""
    lengths, items = [], set()
    with open(path) as handle:
        for line in handle:
            tokens = line.split()
            if not tokens:
                continue
            lengths.append(len(tokens))
            items.update(token.split(":")[0] for token in tokens)
    if not lengths:
        return None
    return {
        "alphabet": len(items),
        "sequences": len(lengths),
        "positions": sum(lengths),
        "mean_length": statistics.mean(lengths),
        "max_length": max(lengths),
    }


def read_ablation(trees):
    """arm cost per (database, flag), taken from every tree given."""
    costs = defaultdict(dict)
    for tree in trees:
        for directory in sorted(glob.glob(os.path.join(tree, "ablation_*/"))):
            path = os.path.join(directory, "raw_results.csv")
            if not os.path.exists(path):
                continue
            for row in csv.DictReader(open(path)):
                try:
                    ratio = float(row["wall_ratio_arm_over_reference"])
                except (KeyError, ValueError):
                    continue
                flag = f"{row['flag']}={row['direction']}"
                costs[row["dataset"]][flag] = (ratio, row.get("separation", ""))
    return costs


def spearman(xs, ys):
    """Rank correlation, ties averaged. Small n here, so this is descriptive."""
    def ranks(values):
        order = sorted(range(len(values)), key=lambda i: values[i])
        out = [0.0] * len(values)
        i = 0
        while i < len(order):
            j = i
            while j + 1 < len(order) and values[order[j + 1]] == values[order[i]]:
                j += 1
            average = (i + j) / 2.0 + 1
            for k in range(i, j + 1):
                out[order[k]] = average
            i = j + 1
        return out

    rx, ry = ranks(xs), ranks(ys)
    n = len(xs)
    mx, my = statistics.mean(rx), statistics.mean(ry)
    num = sum((a - mx) * (b - my) for a, b in zip(rx, ry))
    den = (sum((a - mx) ** 2 for a in rx) * sum((b - my) ** 2 for b in ry)) ** 0.5
    return num / den if den else float("nan")


def cluster_gap(values):
    """Largest gap between consecutive sorted values, and what fraction of the
    range it spans. A big fraction means the values are two clusters, and a
    threshold placed inside the gap is not a fitted number."""
    ordered = sorted(values)
    if len(ordered) < 3 or ordered[-1] == ordered[0]:
        return None
    gaps = [(ordered[i + 1] - ordered[i], ordered[i], ordered[i + 1])
            for i in range(len(ordered) - 1)]
    widest = max(gaps)
    return widest[0] / (ordered[-1] - ordered[0]), widest[1], widest[2]


# The flags worth deciding: each one costs more than noise somewhere.
DECISIVE = ["bound=none=off", "index-intersection=off", "matching2=on", "patternjoin=off"]

PROPERTIES = ["alphabet", "mean_length", "max_length", "sequences", "positions"]


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--results", nargs="+", required=True,
                        help="result trees holding ablation runs")
    parser.add_argument("--datasets", nargs="+", required=True,
                        help="directories holding <NAME>.seq")
    options = parser.parse_args(argv[1:])

    costs = read_ablation(options.results)
    if not costs:
        print("no ablation run found; nothing to derive", file=sys.stderr)
        return 1

    properties = {}
    for directory in options.datasets:
        for path in glob.glob(os.path.join(directory, "*.seq")):
            name = os.path.basename(path)[:-4]
            if name in costs and name not in properties:
                measured = measure_database(path)
                if measured:
                    properties[name] = measured

    usable = sorted(set(costs) & set(properties))
    print(f"databases with both an ablation and a measurement: {len(usable)} "
          f"of {len(costs)} ablated")
    missing = sorted(set(costs) - set(properties))
    if missing:
        print(f"  no .seq found for: {', '.join(missing)}  (excluded, not assumed)")
    if len(usable) < 4:
        print("FAIL: fewer than four comparable databases; nothing can be derived",
              file=sys.stderr)
        return 1

    print()
    print(f"{'database':<22}{'|alphabet|':>11}{'meanLen':>10}{'#seq':>8}", end="")
    for flag in DECISIVE:
        print(f"{flag.split('=')[0][:13]:>15}", end="")
    print()
    for name in sorted(usable, key=lambda d: properties[d]["alphabet"]):
        p = properties[name]
        print(f"{name:<22}{p['alphabet']:>11}{p['mean_length']:>10.1f}{p['sequences']:>8}",
              end="")
        for flag in DECISIVE:
            entry = costs[name].get(flag)
            if not entry:
                print(f"{'-':>15}", end="")
            else:
                mark = "S" if entry[1] == "SEPARATED" else " "
                print(f"{entry[0]:>14.2f}{mark}", end="")
        print()

    print()
    print("Rank correlation of each property against each arm's cost, with n:")
    print(f"{'arm':<26}", end="")
    for prop in PROPERTIES:
        print(f"{prop[:12]:>14}", end="")
    print(f"{'n':>5}")
    best = {}
    for flag in DECISIVE:
        names = [n for n in usable if flag in costs[n]]
        ys = [costs[n][flag][0] for n in names]
        print(f"{flag:<26}", end="")
        scores = {}
        for prop in PROPERTIES:
            xs = [properties[n][prop] for n in names]
            rho = spearman(xs, ys)
            scores[prop] = rho
            print(f"{rho:>14.4f}", end="")
        print(f"{len(names):>5}")
        best[flag] = max(scores, key=lambda p: abs(scores[p]))
    print()
    for flag in DECISIVE:
        print(f"  strongest for {flag:<26}: {best[flag]}")

    print()
    print("Are these clusters or trends? Largest gap as a fraction of the range:")
    for prop in PROPERTIES:
        values = [properties[n][prop] for n in usable]
        gap = cluster_gap(values)
        if gap:
            fraction, low, high = gap
            verdict = "TWO CLUSTERS" if fraction > 0.5 else "spread out"
            print(f"  {prop:<14} widest gap {fraction:5.1%} of range, "
                  f"between {low:.1f} and {high:.1f}   {verdict}")
    print()
    print("A threshold inside a gap that wide is not fitted to anything; the rule")
    print("below separates two groups and does not claim to locate a boundary.")

    # A single rank correlation cannot separate two properties that are themselves
    # correlated across this collection, and alphabet size and sequence length are:
    # every small-alphabet database here is one long sequence. What separates them
    # is a database that sits on the small side of one axis and the large side of
    # the other, and then behaves according to a different axis for a different arm.
    # That case is worth naming, because the whole two-axis claim rests on it.
    print()
    print("Which property predicts which arm, judged per database rather than in bulk:")
    for flag in DECISIVE:
        names = [n for n in usable if flag in costs[n]]
        if len(names) < 4:
            print(f"  {flag}: only {len(names)} databases; not judged")
            continue
        values = {n: costs[n][flag][0] for n in names}
        # "Costly" means the arm moved the time by more than a fifth, which is the
        # resolution the timing protocol itself declares.
        costly = {n for n in names if values[n] > 1.2 or values[n] < 0.8}
        print(f"  {flag}: costly on {sorted(costly)} ({len(costly)}/{len(names)})")
        widths = []
        for prop in PROPERTIES:
            ordered = sorted(names, key=lambda n: properties[n][prop])
            # Try every split point rather than only the widest gap. The question
            # is whether ANY threshold on this property separates the costly
            # databases from the rest; a gap that happens to be wide elsewhere
            # says nothing about that.
            found = None
            for cut in range(len(ordered) - 1):
                low, high = set(ordered[:cut + 1]), set(ordered[cut + 1:])
                if low == costly or high == costly:
                    lo = properties[ordered[cut]][prop]
                    hi = properties[ordered[cut + 1]][prop]
                    side = "low" if low == costly else "high"
                    found = (lo, hi, side)
                    break
            if found:
                lo, hi, side = found
                # When several properties separate the same partition, prefer the
                # one whose admissible interval is widest in relative terms. A cut
                # that has to fall between 4 and 6 is a coincidence of this
                # collection; one that may fall anywhere over a twentyfold range is
                # a margin. This is a tie-break, not evidence, and is labelled so.
                margin = hi / lo if lo > 0 else float("inf")
                widths.append((margin, prop, lo, hi, side))
                print(f"      {prop:<12} SEPARATES exactly, costly on the {side} side, "
                      f"anywhere in ({lo:.1f}, {hi:.1f})  margin {margin:.1f}x")
            else:
                print(f"      {prop:<12} no threshold separates them")
        if widths:
            margin, prop, lo, hi, side = max(widths)
            print(f"      -> widest margin: {prop}, cut anywhere in ({lo:.1f}, {hi:.1f})")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
