#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""SC43 - separation between the nonoverlapping, one-off and disjoint conditions.

Three conditions circulate in this literature under names that are easy to read
as synonyms. They are not. For two occurrences l and l' of a pattern of length m:

    nonoverlapping   for all q in 1..m,  l_q != l'_q       (same index only)
    one-off          pos(l) intersect pos(l') is empty      (every index pair)
    disjoint         max pos(l) < min pos(l')               (intervals apart)

Each is strictly stronger than the one above it, so the optimal selection value
is monotone: WMNOS_nonoverlapping >= WMNOS_one-off >= WMNOS_disjoint. This run
produces the evidence the paper needs for that claim.

What it reports, each with its denominator:

  1. A certified instance on which all three values are DIFFERENT. Every value is
     recomputed by exhaustive search over subsets, from the predicate, so the
     numbers are not copied from any argument made in prose.

  2. A sweep establishing the characterisation: nonoverlapping and one-off differ
     on a pair of occurrences if and only if that pair shares a position at two
     DIFFERENT pattern indices, which forces the pattern to contain a repeated
     item. The sweep checks the necessary direction exhaustively and reports how
     many cases were actually comparable - a sweep that finds no disagreement
     because it enumerated no repeated-item pattern has verified nothing.

  3. Per dataset, the fraction of positions whose item recurs inside the span
     window. This is the precondition for a repeated-item pattern to have any
     occurrence at all, and therefore bounds whether the distinction can touch a
     result on that dataset. It is a data property: it does not depend on the
     machine or the language, so it keeps its validity outside a real experiment
     run. It is NOT a count of how many mined top-k patterns repeat an item;
     that needs the miner and is not measured here.

Fault injection is built in. Run with --inject-fault to replace the
nonoverlapping predicate with one that also forbids sharing across indices; the
characterisation must then fail its non-vacuity check and the process must exit
non-zero. A check that has never rejected anything has never confirmed anything.
"""

import argparse
import hashlib
import itertools
import json
import os
import sys
from datetime import datetime, timezone

SPAN_WINDOW = 8  # matches the span upper bound of the reported configuration


# --------------------------------------------------------------------------
# The three conditions, stated once and used everywhere below.
# --------------------------------------------------------------------------

def compatible_nonoverlapping(a, b):
    """No pattern index maps to the same position in both occurrences."""
    return all(a[q] != b[q] for q in range(len(a)))


def compatible_one_off(a, b):
    """The two occurrences share no position, at any pair of indices."""
    return not (set(a) & set(b))


def compatible_disjoint(a, b):
    """The position intervals do not intersect."""
    return a[-1] < b[0] or b[-1] < a[0]


CONDITIONS = [
    ("nonoverlapping", compatible_nonoverlapping),
    ("one-off", compatible_one_off),
    ("disjoint", compatible_disjoint),
]


def enumerate_occurrences(sequence, pattern, gap_min, gap_max):
    """All index tuples matching the pattern under the gap constraint."""
    found = []

    def extend(index, chosen):
        if index == len(pattern):
            found.append(tuple(chosen))
            return
        if not chosen:
            candidates = range(len(sequence))
        else:
            low = chosen[-1] + 1 + gap_min
            high = min(chosen[-1] + 1 + gap_max, len(sequence) - 1)
            candidates = range(low, high + 1)
        for position in candidates:
            if 0 <= position < len(sequence) and sequence[position] == pattern[index]:
                extend(index + 1, chosen + [position])

    extend(0, [])
    return found


def best_selection(occurrences, compatible, quantity):
    """Exhaustive maximum-weight pairwise-compatible subset. Exponential by
    construction; only ever called on instances small enough to enumerate."""
    best_value, best_set = 0.0, ()
    for size in range(len(occurrences), -1, -1):
        for subset in itertools.combinations(range(len(occurrences)), size):
            if all(compatible(occurrences[x], occurrences[y])
                   for x, y in itertools.combinations(subset, 2)):
                value = sum(sum(quantity[t] for t in occurrences[x]) for x in subset)
                if value > best_value:
                    best_value, best_set = value, subset
    return best_value, best_set


# --------------------------------------------------------------------------
# Part 1 - the certified separating instance
# --------------------------------------------------------------------------

SEPARATING_INSTANCE = {
    "sequence": "AAAABB",
    "quantity": [1, 1, 2, 1, 1, 1],
    "pattern": "AAB",
    "gap_min": 0,
    "gap_max": 1,
    "external_utility": 1,
}


def run_separating_instance(spec):
    occurrences = enumerate_occurrences(
        spec["sequence"], spec["pattern"], spec["gap_min"], spec["gap_max"])
    values, selections = {}, {}
    for name, predicate in CONDITIONS:
        value, subset = best_selection(occurrences, predicate, spec["quantity"])
        values[name] = value
        selections[name] = [tuple(t + 1 for t in occurrences[x]) for x in subset]

    witnesses = []
    for x, y in itertools.combinations(range(len(occurrences)), 2):
        a, b = occurrences[x], occurrences[y]
        verdict = {name: predicate(a, b) for name, predicate in CONDITIONS}
        if verdict["nonoverlapping"] != verdict["one-off"] or \
           verdict["one-off"] != verdict["disjoint"]:
            shared = sorted(p + 1 for p in set(a) & set(b))
            witnesses.append({
                "pair": [tuple(t + 1 for t in a), tuple(t + 1 for t in b)],
                "nonoverlapping": verdict["nonoverlapping"],
                "one_off": verdict["one-off"],
                "disjoint": verdict["disjoint"],
                "shared_positions": shared,
                "reason": (f"shares position {shared} at different pattern indices"
                           if shared else "position-disjoint but intervals cross"),
            })

    strictly_decreasing = (values["nonoverlapping"] > values["one-off"]
                           > values["disjoint"])
    return {
        "spec": spec,
        "occurrences": [tuple(t + 1 for t in o) for o in occurrences],
        "values": values,
        "selections": selections,
        "separating_pairs": witnesses,
        "strictly_decreasing": strictly_decreasing,
    }


# --------------------------------------------------------------------------
# Part 2 - the characterisation sweep
# --------------------------------------------------------------------------

def run_characterisation_sweep(max_length, nonoverlapping_predicate):
    """Exhaustive over short binary sequences. For every (sequence, pattern, gap)
    with at least two occurrences, count pairs on which nonoverlapping and
    one-off disagree, split by whether the pattern repeats an item."""
    patterns = ["AA", "BB", "AB", "BA", "AAA", "AAB", "ABA", "ABB", "BAB"]
    stats = {
        "cases_no_repeated_item": 0, "disagreeing_no_repeated_item": 0,
        "cases_repeated_item": 0, "disagreeing_repeated_item": 0,
        "pairs_no_repeated_item": 0, "pairs_repeated_item": 0,
        "examples": [],
    }
    for length in range(3, max_length + 1):
        for sequence in ("".join(s) for s in itertools.product("AB", repeat=length)):
            for pattern in patterns:
                repeated = len(set(pattern)) < len(pattern)
                for gap_max in (0, 1, 2):
                    occurrences = enumerate_occurrences(sequence, pattern, 0, gap_max)
                    if len(occurrences) < 2:
                        continue
                    pairs = list(itertools.combinations(occurrences, 2))
                    disagree = [(a, b) for a, b in pairs
                                if nonoverlapping_predicate(a, b) != compatible_one_off(a, b)]
                    key = "repeated_item" if repeated else "no_repeated_item"
                    stats[f"cases_{key}"] += 1
                    stats[f"pairs_{key}"] += len(pairs)
                    stats[f"disagreeing_{key}"] += len(disagree)
                    if disagree and repeated and len(stats["examples"]) < 5:
                        a, b = disagree[0]
                        example = {
                            "sequence": sequence, "pattern": pattern,
                            "occurrence_1": tuple(t + 1 for t in a),
                            "occurrence_2": tuple(t + 1 for t in b),
                            "shared_positions": sorted(p + 1 for p in set(a) & set(b)),
                        }
                        # The same witness turns up again under a wider gap bound;
                        # listing it three times would suggest three findings.
                        if example not in stats["examples"]:
                            stats["examples"].append(example)
    # Two-sided verdict. The first is the claim; the second guards against a
    # sweep that agrees with the claim only because it never met a live case.
    stats["necessary_direction_holds"] = stats["disagreeing_no_repeated_item"] == 0
    stats["non_vacuous"] = stats["disagreeing_repeated_item"] > 0
    return stats


# --------------------------------------------------------------------------
# Part 3 - repeated items inside the span window, per dataset
# --------------------------------------------------------------------------

def measure_repeat_rate(path, span_window=SPAN_WINDOW):
    sequences = positions = repeating_positions = sequences_with_repeat = 0
    with open(path) as handle:
        for line in handle:
            tokens = line.split()
            if not tokens:
                continue
            items = [t.split(":")[0] for t in tokens]
            sequences += 1
            positions += len(items)
            seen_here = False
            for t, item in enumerate(items):
                for step in range(1, span_window):
                    if t + step < len(items) and items[t + step] == item:
                        repeating_positions += 1
                        seen_here = True
                        break
            if seen_here:
                sequences_with_repeat += 1
    return {
        "sequences": sequences,
        "positions": positions,
        "positions_with_repeat": repeating_positions,
        "fraction_positions": repeating_positions / positions if positions else None,
        "sequences_with_repeat": sequences_with_repeat,
        "fraction_sequences": sequences_with_repeat / sequences if sequences else None,
    }


DEFAULT_DATASETS = [
    ("OnlineRetail", "data/tierB/OnlineRetail.seq"),
    ("OnlineRetailQty", "data/uci/OnlineRetailQty.seq"),
    ("Yoochoose", "data/tierB/Yoochoose.seq"),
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
    parser.add_argument("--sweep-length", type=int, default=7,
                        help="longest sequence in the characterisation sweep")
    parser.add_argument("--inject-fault", action="store_true",
                        help="replace the nonoverlapping predicate with a wrong one; "
                             "the run must then fail")
    parser.add_argument("--datasets", nargs="*", default=None,
                        help="override the dataset list with paths to .seq files")
    options = parser.parse_args(argv[1:])

    nonoverlapping_predicate = (compatible_one_off if options.inject_fault
                                else compatible_nonoverlapping)

    instance = run_separating_instance(SEPARATING_INSTANCE)
    sweep = run_characterisation_sweep(options.sweep_length, nonoverlapping_predicate)

    targets = ([(os.path.basename(p)[:-4], p) for p in options.datasets]
               if options.datasets else DEFAULT_DATASETS)
    repeat_rates = {}
    for name, path in targets:
        if not os.path.exists(path):
            repeat_rates[name] = {"error": "missing"}
            continue
        row = measure_repeat_rate(path)
        row["sha256_prefix"] = sha256_of(path)[:16]
        repeat_rates[name] = row

    run_id = "SC43_" + datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(os.environ.get("IUOO_RESULTS_DIR", "results"), run_id)
    os.makedirs(out_dir, exist_ok=True)
    metadata = {
        "run_id": run_id,
        "scenario": "SC43",
        "title": "Separation between nonoverlapping, one-off and disjoint",
        "measurement_class": "data property and proposition check; machine-invariant",
        "validity": "keeps its validity outside an independent-machine run; "
                    "no timing is measured here",
        "tool": os.path.abspath(__file__),
        "tool_sha256": sha256_of(os.path.abspath(__file__))[:16],
        "python_version": sys.version.split()[0],
        "cmdline": " ".join(argv),
        "fault_injected": options.inject_fault,
        "span_window": SPAN_WINDOW,
        "started_at": datetime.now(timezone.utc).isoformat(),
    }
    payload = {"separating_instance": instance, "characterisation": sweep,
               "repeat_rates": repeat_rates}
    with open(os.path.join(out_dir, "run_meta.json"), "w") as handle:
        json.dump(metadata, handle, indent=2)
    with open(os.path.join(out_dir, "raw_results.json"), "w") as handle:
        json.dump(payload, handle, indent=2)

    # ---- report -----------------------------------------------------------
    spec = instance["spec"]
    print(f"run_id={run_id}")
    print()
    print("PART 1 - one instance, three different values")
    print(f"  sequence   {' '.join(spec['sequence'])}")
    print(f"  quantity   {' '.join(map(str, spec['quantity']))}")
    print(f"  pattern    {spec['pattern']}   "
          f"gap in [{spec['gap_min']},{spec['gap_max']}]   u(x)=1")
    print(f"  occurrences {instance['occurrences']}")
    for name, _ in CONDITIONS:
        print(f"  {name:<15s} WMNOS = {instance['values'][name]:5.0f}"
              f"   keeps {instance['selections'][name]}")
    for witness in instance["separating_pairs"]:
        print(f"  separating pair {witness['pair'][0]} & {witness['pair'][1]}: "
              f"{witness['reason']}")
    print(f"  strictly decreasing: {instance['strictly_decreasing']}")

    print()
    print("PART 2 - nonoverlapping vs one-off differ only on repeated-item patterns")
    print(f"  patterns without a repeated item : "
          f"{sweep['disagreeing_no_repeated_item']} disagreeing pairs "
          f"/ {sweep['pairs_no_repeated_item']} pairs "
          f"over {sweep['cases_no_repeated_item']} cases")
    print(f"  patterns with a repeated item    : "
          f"{sweep['disagreeing_repeated_item']} disagreeing pairs "
          f"/ {sweep['pairs_repeated_item']} pairs "
          f"over {sweep['cases_repeated_item']} cases")
    for example in sweep["examples"][:3]:
        print(f"    e.g. sequence {example['sequence']} pattern {example['pattern']}: "
              f"{example['occurrence_1']} & {example['occurrence_2']} "
              f"share position {example['shared_positions']}")
    print(f"  necessary direction holds : {sweep['necessary_direction_holds']}")
    print(f"  non-vacuous               : {sweep['non_vacuous']}")

    print()
    print(f"PART 3 - item recurs inside a window of {SPAN_WINDOW} positions")
    print(f"  {'dataset':<18}{'#seq':>8}{'#pos':>10}{'%pos':>9}{'%seq':>9}")
    for name, row in repeat_rates.items():
        if "error" in row:
            print(f"  {name:<18}{row['error']:>8}")
            continue
        print(f"  {name:<18}{row['sequences']:>8}{row['positions']:>10}"
              f"{100 * row['fraction_positions']:>8.2f}%"
              f"{100 * row['fraction_sequences']:>8.2f}%")

    print()
    print(f"artifact={out_dir}")

    failures = []
    if not instance["strictly_decreasing"]:
        failures.append("the certified instance did not separate all three values")
    if not sweep["necessary_direction_holds"]:
        failures.append("a pattern without a repeated item produced a disagreement")
    if not sweep["non_vacuous"]:
        failures.append("no repeated-item case disagreed; the sweep verified nothing")
    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
