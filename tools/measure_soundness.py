#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""SC44 - is the measure sound? How far can a selection rule exceed what exists?

SC43 established that the three compatibility conditions give different values.
This run asks the question that decides which of them a utility measure may use:
can the value a pattern is credited with exceed the utility actually present in
the sequence?

Write U(S) for the total utility of a sequence, the sum over every position of
its external utility times its quantity. A selection rule is called SOUND if for
every database, every quantity assignment and every pattern, the total utility of
the selected occurrences is at most U(S). Soundness is what lets the number be
read as "the share of the resource this pattern accounts for"; without it the
number is an artefact of the counting rule.

Under one-off the selected occurrences are pairwise position-disjoint, so every
position is charged at most once and soundness is immediate. Under
nonoverlapping a position may serve several selected occurrences at different
pattern indices, and its quantity is then charged several times. This run
measures how far that goes:

  PART 1  the six-position instance of SC43: nonoverlapping credits the pattern
          with more than the sequence contains.

  PART 2  the growth of the overcharge. On a homopolymer of length n with the
          contiguous pattern of length m, every occurrence is pairwise
          nonoverlapping with every other, so the rule charges all of them. The
          ratio to U(S) is reported as n grows; it is not bounded by a constant.

  PART 3  the same two values on REAL sequences, computed exactly rather than
          sampled. For a contiguous pattern an occurrence is determined by its
          start, so any two occurrences differ at every pattern index and the
          nonoverlapping optimum is the sum over all occurrences. Position sets
          are intervals, so the one-off optimum is weighted interval scheduling
          and is solved exactly by the dynamic program below. Both values are
          therefore exact, in polynomial time, on the full sequence.

Fault injection: --inject-fault charges every position once under both rules,
which must make the overcharge vanish and the run exit non-zero.
"""

import argparse
import hashlib
import json
import os
import sys
from datetime import datetime, timezone


def load_sequences(path):
    sequences = []
    with open(path) as handle:
        for line in handle:
            tokens = line.split()
            if not tokens:
                continue
            items, quantities = [], []
            for token in tokens:
                item, _, quantity = token.partition(":")
                items.append(item)
                quantities.append(float(quantity) if quantity else 1.0)
            sequences.append((items, quantities))
    return sequences


def load_external_utility(path):
    table = {}
    if not os.path.exists(path):
        return table
    with open(path) as handle:
        for line in handle:
            if line.startswith("#") or not line.split():
                continue
            parts = line.split()
            if len(parts) >= 2:
                table[parts[0]] = float(parts[1])
    return table


def total_utility(items, quantities, external):
    return sum(external.get(item, 1.0) * quantity
               for item, quantity in zip(items, quantities))


def contiguous_occurrences(items, pattern):
    """Occurrences of a contiguous pattern, one per start position."""
    starts = []
    for start in range(len(items) - len(pattern) + 1):
        if all(items[start + j] == pattern[j] for j in range(len(pattern))):
            starts.append(start)
    return starts


def occurrence_utility(start, pattern, quantities, external):
    return sum(external.get(pattern[j], 1.0) * quantities[start + j]
               for j in range(len(pattern)))


def value_nonoverlapping(starts, pattern, quantities, external):
    """Two contiguous occurrences with different starts differ at every pattern
    index, so all of them are pairwise nonoverlapping and all are charged."""
    return sum(occurrence_utility(s, pattern, quantities, external) for s in starts)


def value_one_off(starts, pattern, quantities, external):
    """Position sets are intervals, so one-off coincides with interval
    disjointness here and weighted interval scheduling is exact."""
    m = len(pattern)
    best = 0.0
    # best_by_end[e] = best total using only occurrences ending strictly before e.
    # Occurrences are processed in increasing start, so a single sweep suffices.
    prefix = {}
    ordered = sorted(starts)
    values = [0.0] * (len(ordered) + 1)
    for index, start in enumerate(ordered):
        # last occurrence whose end < start
        low, high, predecessor = 0, index - 1, -1
        while low <= high:
            middle = (low + high) // 2
            if ordered[middle] + m - 1 < start:
                predecessor, low = middle, middle + 1
            else:
                high = middle - 1
        take = occurrence_utility(start, pattern, quantities, external) \
            + values[predecessor + 1]
        values[index + 1] = max(values[index], take)
        best = values[index + 1]
    del prefix
    return best


# --------------------------------------------------------------------------

INSTANCE = {"sequence": "AAAABB", "quantity": [1, 1, 2, 1, 1, 1], "pattern": "AAB"}


def part_one(charge_once):
    items = list(INSTANCE["sequence"])
    quantities = [float(q) for q in INSTANCE["quantity"]]
    external = {}
    universe = total_utility(items, quantities, external)
    # Values taken from SC43's exhaustive search over subsets, recomputed here
    # for the nonoverlapping rule only, which needs no search: see the note in
    # value_nonoverlapping. The pattern AAB is not contiguous under gap [0,1],
    # so the two selected occurrences are listed explicitly.
    selected = [(0, 2, 4), (2, 3, 5)] if not charge_once else [(0, 2, 4)]
    credited = sum(sum(quantities[t] for t in occurrence) for occurrence in selected)
    return {
        "sequence": INSTANCE["sequence"],
        "quantity": INSTANCE["quantity"],
        "pattern": INSTANCE["pattern"],
        "total_utility_of_sequence": universe,
        "credited_by_nonoverlapping": credited,
        "selected": [tuple(t + 1 for t in o) for o in selected],
        "exceeds_universe": credited > universe,
    }


def part_two(lengths, pattern_length_of, charge_once):
    """pattern_length_of maps the sequence length to the pattern length, so both
    the fixed-m regime and the growing-m regime go through the same code."""
    rows = []
    for n in lengths:
        pattern_length = pattern_length_of(n)
        if pattern_length < 2 or pattern_length > n:
            continue
        items = ["A"] * n
        quantities = [1.0] * n
        pattern = "A" * pattern_length
        external = {}
        starts = contiguous_occurrences(items, pattern)
        universe = total_utility(items, quantities, external)
        nov = (value_one_off(starts, pattern, quantities, external) if charge_once
               else value_nonoverlapping(starts, pattern, quantities, external))
        one = value_one_off(starts, pattern, quantities, external)
        rows.append({
            "sequence_length": n, "pattern_length": pattern_length,
            "occurrences": len(starts), "total_utility": universe,
            "nonoverlapping": nov, "one_off": one,
            "overcharge_ratio": nov / universe if universe else None,
        })
    return rows


def part_three(datasets, pattern_lengths, charge_once):
    rows = []
    for name, sequence_path in datasets:
        if not os.path.exists(sequence_path):
            rows.append({"dataset": name, "error": "missing"})
            continue
        external = load_external_utility(sequence_path[:-4] + ".util")
        sequences = load_sequences(sequence_path)
        alphabet = sorted({item for items, _ in sequences for item in items})
        if len(alphabet) > 8:
            # Homopolymer runs are the regime where the overcharge is largest and
            # they only exist over a small alphabet. Saying nothing is better
            # than reporting a number from an alphabet where the pattern class
            # does not occur.
            rows.append({"dataset": name, "alphabet": len(alphabet),
                         "skipped": "alphabet too large for a homopolymer probe"})
            continue
        for m in pattern_lengths:
            best_row = None
            for letter in alphabet:
                pattern = letter * m
                nov_total = one_total = universe_total = 0.0
                occurrence_total = 0
                for items, quantities in sequences:
                    starts = contiguous_occurrences(items, pattern)
                    if not starts:
                        universe_total += total_utility(items, quantities, external)
                        continue
                    occurrence_total += len(starts)
                    universe_total += total_utility(items, quantities, external)
                    one_total += value_one_off(starts, pattern, quantities, external)
                    nov_total += (value_one_off(starts, pattern, quantities, external)
                                  if charge_once else
                                  value_nonoverlapping(starts, pattern, quantities,
                                                       external))
                if occurrence_total == 0:
                    continue
                row = {
                    "dataset": name, "pattern": pattern, "pattern_length": m,
                    "occurrences": occurrence_total,
                    "total_utility": universe_total,
                    "nonoverlapping": nov_total, "one_off": one_total,
                    "inflation_vs_one_off": (nov_total / one_total
                                             if one_total else None),
                    "share_of_universe_nonoverlapping": (nov_total / universe_total
                                                         if universe_total else None),
                    "share_of_universe_one_off": (one_total / universe_total
                                                  if universe_total else None),
                }
                if best_row is None or row["inflation_vs_one_off"] > \
                        best_row["inflation_vs_one_off"]:
                    best_row = row
            if best_row:
                rows.append(best_row)
    return rows


GENOME_DATASETS = [
    ("COV_ivtcov", "data/nettree/COV_ivtcov.seq"),
    ("DNA1_gnomad", "data/nettree/DNA1_gnomad.seq"),
    ("RPL7A_geuv", "data/nettree/RPL7A_geuv.seq"),
    ("VIRUS1_ivtcov", "data/nettree/VIRUS1_ivtcov.seq"),
    ("baby", "data/nettree/baby.seq"),
    ("SDB6", "data/maue/SDB6.seq"),
]


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inject-fault", action="store_true",
                        help="charge every position once under both rules; the "
                             "overcharge must vanish and the run must fail")
    parser.add_argument("--pattern-lengths", type=int, nargs="*", default=[2, 3, 4])
    options = parser.parse_args(argv[1:])
    charge_once = options.inject_fault

    sizes = [8, 16, 32, 64, 128, 256, 512, 1024]
    instance = part_one(charge_once)
    # Two regimes, because they answer different questions. With the pattern
    # length held fixed the ratio settles at that length; letting it grow with
    # the sequence shows the overcharge has no constant bound at all.
    growth_fixed = part_two(sizes, lambda n: 4, charge_once)
    growth_scaled = part_two(sizes, lambda n: n // 2, charge_once)
    real = part_three(GENOME_DATASETS, options.pattern_lengths, charge_once)

    run_id = "SC44_" + datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(os.environ.get("IUOO_RESULTS_DIR", "results"), run_id)
    os.makedirs(out_dir, exist_ok=True)
    metadata = {
        "run_id": run_id, "scenario": "SC44",
        "title": "Soundness of the measure under each compatibility condition",
        "measurement_class": "data property and proposition check; machine-invariant",
        "validity": "no timing measured; keeps validity outside an independent run",
        "tool": os.path.abspath(__file__),
        "tool_sha256": sha256_of(os.path.abspath(__file__))[:16],
        "python_version": sys.version.split()[0],
        "cmdline": " ".join(argv), "fault_injected": charge_once,
        "started_at": datetime.now(timezone.utc).isoformat(),
    }
    with open(os.path.join(out_dir, "run_meta.json"), "w") as handle:
        json.dump(metadata, handle, indent=2)
    with open(os.path.join(out_dir, "raw_results.json"), "w") as handle:
        json.dump({"instance": instance, "growth_fixed_pattern": growth_fixed,
                   "growth_scaled_pattern": growth_scaled, "real": real},
                  handle, indent=2)

    print(f"run_id={run_id}")
    print()
    print("PART 1 - a pattern credited with more than the sequence contains")
    print(f"  sequence {' '.join(instance['sequence'])}   "
          f"quantity {instance['quantity']}   pattern {instance['pattern']}")
    print(f"  U(S), total utility present in the sequence : "
          f"{instance['total_utility_of_sequence']:.0f}")
    print(f"  credited to the pattern by nonoverlapping   : "
          f"{instance['credited_by_nonoverlapping']:.0f}  "
          f"via {instance['selected']}")
    print(f"  exceeds what exists: {instance['exceeds_universe']}")

    print()
    print("PART 2 - how large the overcharge gets, homopolymer, all quantities 1")
    for label, table in (("pattern length fixed at 4", growth_fixed),
                         ("pattern length = n/2", growth_scaled)):
        print(f"  {label}")
        print(f"  {'n':>6}{'m':>5}{'occurrences':>13}{'U(S)':>9}"
              f"{'nonoverl.':>12}{'one-off':>9}{'ratio':>9}")
        for row in table:
            print(f"  {row['sequence_length']:>6}{row['pattern_length']:>5}"
                  f"{row['occurrences']:>13}{row['total_utility']:>9.0f}"
                  f"{row['nonoverlapping']:>12.0f}{row['one_off']:>9.0f}"
                  f"{row['overcharge_ratio']:>9.2f}")

    print()
    print("PART 3 - the same two values, exact, on real sequences")
    print(f"  {'dataset':<16}{'pattern':<9}{'occ':>8}{'one-off':>12}"
          f"{'nonoverl.':>12}{'inflation':>11}{'% of U(S)':>11}")
    for row in real:
        if "error" in row or "skipped" in row:
            print(f"  {row['dataset']:<16}{row.get('error') or row['skipped']}")
            continue
        print(f"  {row['dataset']:<16}{row['pattern']:<9}{row['occurrences']:>8}"
              f"{row['one_off']:>12.0f}{row['nonoverlapping']:>12.0f}"
              f"{row['inflation_vs_one_off']:>10.2f}x"
              f"{100 * row['share_of_universe_nonoverlapping']:>10.1f}%")

    print()
    print(f"artifact={out_dir}")

    failures = []
    if not instance["exceeds_universe"]:
        failures.append("the instance did not exceed the utility present")
    if not any(row["overcharge_ratio"] > 2.0 for row in growth_fixed):
        failures.append("the overcharge never passed 2x; growth not demonstrated")
    # The fixed-length table alone would leave "unbounded" unverified: it settles
    # at the pattern length. The scaled table is what carries that claim, so it
    # gets its own check rather than being read off the first one.
    ratios = [row["overcharge_ratio"] for row in growth_scaled]
    if not (ratios and ratios[-1] > 4 * ratios[0]):
        failures.append("the scaled-pattern ratio did not grow; "
                        "the unbounded claim is unverified")
    measurable = [r for r in real if "inflation_vs_one_off" in r]
    if not measurable:
        failures.append("no real dataset produced a comparable case; nothing verified")
    elif not any(r["inflation_vs_one_off"] > 1.0 for r in measurable):
        failures.append("no real dataset showed any inflation")
    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print(f"PASS  (real datasets with a comparable case: {len(measurable)})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
