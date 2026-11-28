#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""SC47 - audit of the complexity claims made about the three conditions.

Three claims have been written into code comments, the scenario registry and a
draft section. None of them was checked. This run checks each against an
exhaustive oracle on random instances and reports which survive.

  CLAIM A  Under the DISJOINT condition the selection problem is classical
           weighted interval scheduling and is solved exactly by the
           end-position recurrence, for every gap bound.

  CLAIM B  Under the NON-OVERLAPPING condition, bounded span admits an exact
           sliding-window dynamic program, by the same construction that the
           one-off solver uses. If B holds, then the sentence written into
           NonOverlappingSelector and into the SC45/SC46 registry entries --
           "the optimum has no polynomial algorithm here" -- is FALSE for the
           bounded-span regime, which is the regime the paper reports.

  CLAIM C  Under NON-OVERLAPPING with unbounded span and pattern length at least
           three, the problem is NP-hard. This one is NOT checked here and must
           not be asserted: the feasible sets are the intersection of one
           partition matroid per pattern index, and three-matroid intersection
           is NP-hard in general, but a general hardness result says nothing
           about this restricted family. Reported as OPEN.

The window state for claim B: two occurrences conflict only if they share a
position, and each spans at most W positions, so the two starts lie within W of
each other. Carrying, for every position inside the trailing window, the set of
pattern indices already consumed at that position separates past from future.
That is the one-off state with a subset of indices in place of a single bit.

Fault injection is built in and is what makes the check worth anything: with
--inject-fault the window solver uses the one-off conflict test instead of the
non-overlapping one, and the comparison against the oracle must then fail.
"""

import argparse
import hashlib
import itertools
import json
import os
import random
import sys
from datetime import datetime, timezone


def enumerate_occurrences(sequence, pattern, gap_min, gap_max, span_max):
    found = []

    def extend(index, chosen):
        if index == len(pattern):
            if chosen[-1] - chosen[0] + 1 <= span_max:
                found.append(tuple(chosen))
            return
        if not chosen:
            candidates = range(len(sequence))
        else:
            low = chosen[-1] + 1 + gap_min
            high = min(chosen[-1] + 1 + gap_max, len(sequence) - 1)
            candidates = range(low, high + 1)
        for position in candidates:
            if sequence[position] == pattern[index]:
                if chosen and position - chosen[0] + 1 > span_max:
                    continue
                extend(index + 1, chosen + [position])

    extend(0, [])
    return sorted(found, key=lambda o: (o[-1], o))


def conflict_nonoverlapping(a, b):
    return any(a[q] == b[q] for q in range(len(a)))


def conflict_one_off(a, b):
    return bool(set(a) & set(b))


def conflict_disjoint(a, b):
    return not (a[-1] < b[0] or b[-1] < a[0])


def oracle(occurrences, conflict, weight):
    """Exhaustive maximum over every subset. The reference for all three claims."""
    best = 0.0
    for size in range(len(occurrences), -1, -1):
        for subset in itertools.combinations(range(len(occurrences)), size):
            if all(not conflict(occurrences[x], occurrences[y])
                   for x, y in itertools.combinations(subset, 2)):
                best = max(best, sum(weight(occurrences[x]) for x in subset))
    return best


def endpoint_recurrence(occurrences, weight):
    """Claim A: weighted interval scheduling over [first, last]."""
    ordered = sorted(occurrences, key=lambda o: o[-1])
    values = [0.0] * (len(ordered) + 1)
    for index, o in enumerate(ordered):
        predecessor = -1
        for j in range(index - 1, -1, -1):
            if ordered[j][-1] < o[0]:
                predecessor = j
                break
        values[index + 1] = max(values[index],
                                weight(o) + values[predecessor + 1])
    return values[-1]


def window_dp_nonoverlapping(occurrences, weight, span_max, use_wrong_conflict=False):
    """Claim B: sliding window whose state records, per position still inside the
    window, which pattern indices have been consumed there."""
    ordered = sorted(occurrences, key=lambda o: (o[-1], o))
    # state: frozenset of (position, index) pairs, pruned to the live window.
    states = {frozenset(): 0.0}
    for o in ordered:
        horizon = o[-1] - span_max + 1
        pruned = {}
        for state, value in states.items():
            key = frozenset((p, q) for p, q in state if p >= horizon)
            if pruned.get(key, -1.0) < value:
                pruned[key] = value
        states = pruned

        added = {}
        for state, value in states.items():
            if use_wrong_conflict:
                # The one-off test: forbids reuse of a position at ANY index.
                blocked = any(p in {q for q, _ in state} for p in o)
            else:
                blocked = any((o[q], q) in state for q in range(len(o)))
            if blocked:
                continue
            new = state | frozenset((o[q], q) for q in range(len(o)))
            candidate = value + weight(o)
            if added.get(new, -1.0) < candidate:
                added[new] = candidate
        for state, value in added.items():
            if states.get(state, -1.0) < value:
                states[state] = value
    return max(states.values()) if states else 0.0


def random_instance(rng, alphabet, length, pattern_length):
    sequence = [rng.choice(alphabet) for _ in range(length)]
    pattern = [rng.choice(alphabet) for _ in range(pattern_length)]
    quantities = {t: rng.randint(1, 9) for t in range(length)}
    return sequence, pattern, quantities


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cases", type=int, default=4000)
    parser.add_argument("--seed", type=int, default=20260814)
    parser.add_argument("--inject-fault", action="store_true")
    options = parser.parse_args(argv[1:])

    rng = random.Random(options.seed)
    stats = {
        "a_compared": 0, "a_mismatch": 0,
        "b_compared": 0, "b_mismatch": 0,
        "b_compared_with_gap": 0, "b_mismatch_with_gap": 0,
        "b_compared_repeated_item": 0, "b_mismatch_repeated_item": 0,
        "instances_generated": 0, "instances_with_two_or_more_occurrences": 0,
        "max_occurrences_seen": 0, "examples": [],
    }

    for _ in range(options.cases):
        alphabet = "AB" if rng.random() < 0.7 else "ABC"
        length = rng.randint(4, 9)
        pattern_length = rng.randint(2, 3)
        gap_max = rng.choice([0, 1, 2])
        span_max = rng.randint(pattern_length, pattern_length + 3)
        sequence, pattern, quantities = random_instance(
            rng, alphabet, length, pattern_length)
        occurrences = enumerate_occurrences(sequence, pattern, 0, gap_max, span_max)
        stats["instances_generated"] += 1
        if len(occurrences) < 2 or len(occurrences) > 12:
            continue
        stats["instances_with_two_or_more_occurrences"] += 1
        stats["max_occurrences_seen"] = max(stats["max_occurrences_seen"],
                                            len(occurrences))
        weight = lambda o: sum(quantities[t] for t in o)
        repeated_item = len(set(pattern)) < len(pattern)

        # ---- CLAIM A ----
        reference_disjoint = oracle(occurrences, conflict_disjoint, weight)
        computed_disjoint = endpoint_recurrence(occurrences, weight)
        stats["a_compared"] += 1
        if abs(reference_disjoint - computed_disjoint) > 1e-9:
            stats["a_mismatch"] += 1

        # ---- CLAIM B ----
        reference_nov = oracle(occurrences, conflict_nonoverlapping, weight)
        computed_nov = window_dp_nonoverlapping(
            occurrences, weight, span_max, options.inject_fault)
        stats["b_compared"] += 1
        mismatch = abs(reference_nov - computed_nov) > 1e-9
        if mismatch:
            stats["b_mismatch"] += 1
            if len(stats["examples"]) < 3:
                stats["examples"].append({
                    "sequence": "".join(sequence), "pattern": "".join(pattern),
                    "gap_max": gap_max, "span_max": span_max,
                    "oracle": reference_nov, "window_dp": computed_nov,
                })
        if gap_max > 0:
            stats["b_compared_with_gap"] += 1
            stats["b_mismatch_with_gap"] += int(mismatch)
        if repeated_item:
            stats["b_compared_repeated_item"] += 1
            stats["b_mismatch_repeated_item"] += int(mismatch)

    run_id = "SC47_" + datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(os.environ.get("IUOO_RESULTS_DIR", "results"), run_id)
    os.makedirs(out_dir, exist_ok=True)
    tool = os.path.abspath(__file__)
    digest = hashlib.sha256()
    with open(tool, "rb") as handle:
        digest.update(handle.read())
    metadata = {
        "run_id": run_id, "scenario": "SC47",
        "title": "Audit of the complexity claims about the three conditions",
        "measurement_class": "proposition check; machine-invariant, no timing",
        "tool": os.path.relpath(tool, os.path.dirname(os.path.dirname(tool))).replace(os.sep, "/"),
        "tool_sha256": digest.hexdigest()[:16],
        "python_version": sys.version.split()[0], "cmdline": " ".join(argv),
        "seed": options.seed, "fault_injected": options.inject_fault,
        "started_at": datetime.now(timezone.utc).isoformat(),
    }
    with open(os.path.join(out_dir, "run_meta.json"), "w") as handle:
        json.dump(metadata, handle, indent=2)
    with open(os.path.join(out_dir, "raw_results.json"), "w") as handle:
        json.dump(stats, handle, indent=2)

    print(f"run_id={run_id}")
    print(f"instances generated                 : {stats['instances_generated']}")
    print(f"instances usable (2..12 occurrences): "
          f"{stats['instances_with_two_or_more_occurrences']}  "
          f"(largest {stats['max_occurrences_seen']} occurrences)")
    print()
    print("CLAIM A - disjoint is weighted interval scheduling")
    print(f"  mismatches vs oracle : {stats['a_mismatch']} / {stats['a_compared']}")
    print()
    print("CLAIM B - non-overlapping under bounded span has a window DP")
    print(f"  mismatches vs oracle : {stats['b_mismatch']} / {stats['b_compared']}")
    print(f"    of which gap > 0   : {stats['b_mismatch_with_gap']} "
          f"/ {stats['b_compared_with_gap']}")
    print(f"    repeated-item pat. : {stats['b_mismatch_repeated_item']} "
          f"/ {stats['b_compared_repeated_item']}")
    for example in stats["examples"]:
        print(f"    counterexample: {example}")
    print()
    print("CLAIM C - NP-hardness for unbounded span, pattern length >= 3")
    print("  NOT CHECKED. Three-matroid intersection is NP-hard in general, but")
    print("  that says nothing about this restricted family. Status: OPEN.")
    print()
    print(f"artifact={out_dir}")

    failures = []
    # The denominators are guarded first: a sweep that generated no comparable
    # instance would print zeros for both claims and look like a clean pass.
    if stats["b_compared_with_gap"] == 0:
        failures.append("no instance with gap > 0 was comparable; claim B untested "
                        "exactly where it matters")
    if stats["b_compared_repeated_item"] == 0:
        failures.append("no repeated-item pattern was comparable; the two conditions "
                        "could not differ in any case checked")
    if stats["a_mismatch"] > 0:
        failures.append(f"claim A refuted on {stats['a_mismatch']} instances")
    if stats["b_mismatch"] > 0:
        failures.append(f"claim B refuted on {stats['b_mismatch']} instances")
    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print("PASS  (claims A and B hold on every comparable instance)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
