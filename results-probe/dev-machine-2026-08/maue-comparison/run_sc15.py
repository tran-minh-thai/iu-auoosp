"""SC15 — MAUE-Miner, the one published method that already has internal utility.

Why this scenario exists. SC14 measured what a count-driven selector loses once
positions carry quantities, but it had to *supply* the quantities: HAOP-Miner's
data has none. Đ19 found MAUE-Miner (Dong, Liu, Wu, Future Generation Computer
Systems, 2025), which mines one-off high average utility episodes and whose data
**already carries a per-position utility**. So the same measurement can be made
with nothing invented: their sequences, their quantities, their constraint, their
selector.

That also makes SC15 the scenario that decides what is left of the contribution.
If a published method with internal utility already solved the selection problem,
there is nothing here. It does not: their selector is

    def newsup(timestamp_list, n, p):

which takes no utility argument and reads no utility global, so it cannot choose
by weight. It takes the leftmost still-available position at each pattern index,
and ``average_utility`` then sums the weights of exactly that set. Their measure
is defined by the traversal, not by an optimisation. SC15 measures the size of
the gap that leaves.

Two failures are kept apart, because they are different defects:

* a **count** deficit — the traversal leaves occurrences unused that a better
  traversal would have taken. Nothing to do with utility.
* a **weight** deficit on instances where the count is already optimal — the
  traversal takes the wrong occurrences. This is the one internal utility causes,
  and it is the paper's claim.

The ``uniform`` quantity arm is the negative control: replacing their quantities
with all-ones makes weight proportional to count, so any weight loss there on a
count-optimal instance is a harness defect rather than an effect. Their own
quantities are used unaltered in the other arm — no regime is invented, so no
regime can be accused of being chosen to flatter the result.

Their constraint. ``time_ok`` bounds the time between **consecutive** matched
positions and their timestamps are a uniform ten minutes apart, so the condition
is ``t_{j+1} − t_j ≤ maxtime/600``. Their shipped ``maxtime = 10800`` gives a
bound of 18. Smaller bounds are also run, because inside a window of twenty
positions a bound of 18 barely binds, and a constraint that never binds cannot
show whether it matters.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import platform
import random
import statistics
import subprocess
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
UPSTREAM = HERE.parents[1] / "third_party" / "maue"
DATASETS = UPSTREAM / "DataSets"

WINDOW_LENGTHS = [12, 16, 20]
PATTERN_LENGTHS = [2, 3]
# 18 is theirs (maxtime = 10800 seconds at 600 seconds per step); the others make
# the constraint actually bind inside a window this short.
MAX_DISTANCES = [2, 4, 18]
SHIPPED_DISTANCE = 18
QUANTITY_ARMS = ["theirs", "uniform"]


def load(name: str) -> tuple[list[str], list[list[float]]]:
    """Their event sequences and the per-position utilities that accompany them."""
    events = [line.strip() for line in (DATASETS / f"{name}.txt").read_text().splitlines()
              if line.strip()]
    digits = [line.strip() for line in (DATASETS / f"{name}_NoExt.txt").read_text().splitlines()
              if line.strip()]
    if len(events) != len(digits):
        raise SystemExit(f"{name}: {len(events)} event lines but {len(digits)} utility lines")
    for i, (e, d) in enumerate(zip(events, digits)):
        if len(e) != len(d):
            raise SystemExit(
                f"{name} line {i}: {len(e)} events but {len(d)} utility digits. The "
                f"position-by-position correspondence this scenario rests on does not "
                f"hold for this file; stop rather than pairing them approximately.")
    return events, [[float(c) for c in d] for d in digits]


def coefficient_of_variation(values: list[float]) -> float:
    mean = statistics.fmean(values)
    return 0.0 if mean == 0 else statistics.pstdev(values) / mean


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def draw(rng: random.Random, events: list[str], utilities: list[list[float]],
         length: int, pattern_length: int, max_distance: int):
    """A window of their data, and a pattern read off a real tuple inside it.

    The tuple respects the distance bound, so the pattern is one their own search
    could reach. Drawing from the alphabet instead would mostly produce candidates
    with no occurrence, which measures nothing.
    """
    usable = [i for i, e in enumerate(events) if len(e) > length]
    if not usable:
        return None
    row = rng.choice(usable)
    start = rng.randrange(0, len(events[row]) - length)
    window = events[row][start:start + length]
    quantities = utilities[row][start:start + length]

    positions = [rng.randrange(0, length)]
    for _ in range(pattern_length - 1):
        lowest = positions[-1] + 1
        highest = min(length - 1, positions[-1] + max_distance)
        if lowest > highest:
            return None
        positions.append(rng.randrange(lowest, highest + 1))
    pattern = "".join(window[p] for p in positions)
    return window, pattern, quantities


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=HERE.parent)
    parser.add_argument("--replicates", type=int, default=40)
    parser.add_argument("--seed", type=int, default=20260809)
    parser.add_argument("--baseline-python", required=True,
                        help="interpreter of the SEPARATE environment holding the "
                             "baseline's dependencies (dateutil, numpy); "
                             "analysis/requirements.txt requires it be kept apart")
    args = parser.parse_args(argv)

    names = [f"SDB{n}" for n in range(2, 9)]
    corpora = {name: load(name) for name in names}
    print(f"datasets loaded     : {', '.join(names)}")
    for name, (_, utilities) in corpora.items():
        flat = [q for row in utilities for q in row]
        print(f"  {name:<6} positions={len(flat):>6} quantity cv={coefficient_of_variation(flat):.4f}")

    rng = random.Random(args.seed)
    instances = []
    skipped = 0
    for name in names:
        events, utilities = corpora[name]
        for length in WINDOW_LENGTHS:
            for pattern_length in PATTERN_LENGTHS:
                for max_distance in MAX_DISTANCES:
                    for arm in QUANTITY_ARMS:
                        for replicate in range(args.replicates):
                            drawn = draw(rng, events, utilities, length,
                                         pattern_length, max_distance)
                            if drawn is None:
                                skipped += 1
                                continue
                            window, pattern, quantities = drawn
                            if arm == "uniform":
                                quantities = [1.0] * len(window)
                            instances.append({
                                "id": f"i{len(instances):06d}",
                                "dataset": name,
                                "window_length": length,
                                "pattern_length": pattern_length,
                                "max_distance": max_distance,
                                "quantity_arm": arm,
                                "sequence": window,
                                "pattern": pattern,
                                "quantities": quantities,
                            })
    print(f"instances generated : {len(instances)} ({skipped} draws discarded as infeasible)")

    probe_input = "".join(
        f"{i['id']} {i['sequence']} {i['pattern']} {i['max_distance']}\n" for i in instances)
    probe = subprocess.run([args.baseline_python, str(HERE / "maue_probe.py")],
                           input=probe_input, capture_output=True, text=True)
    if probe.returncode != 0:
        print(probe.stdout, file=sys.stderr)
        print(probe.stderr, file=sys.stderr)
        raise SystemExit("maue_probe.py failed; see above")

    theirs = {}
    for line in probe.stdout.splitlines():
        fields = line.split()
        chosen = []
        if len(fields) > 2 and fields[2]:
            chosen = [[int(p) for p in tup.split(",")] for tup in fields[2].split(";")]
        theirs[fields[0]] = (int(fields[1]), chosen)

    exact_input = "".join(
        f"{i['id']} {i['sequence']} {i['pattern']} "
        f"{','.join(str(q) for q in i['quantities'])} {i['max_distance']}\n"
        for i in instances)
    exact_run = subprocess.run(["java", "-cp", str(HERE), "MaueExact"],
                               input=exact_input, capture_output=True, text=True)
    if exact_run.returncode != 0:
        print(exact_run.stdout, file=sys.stderr)
        print(exact_run.stderr, file=sys.stderr)
        raise SystemExit("MaueExact failed; see above")

    exact = {line.split()[0]: line.split()[1:] for line in exact_run.stdout.splitlines()}

    rows = []
    unsolved = 0
    for instance in instances:
        identifier = instance["id"]
        their_count, their_chosen = theirs[identifier]
        occurrences, opt_count, opt_weight, opt_tied, states = exact[identifier]
        if opt_count == "UNSOLVED":
            unsolved += 1
            continue

        quantities = instance["quantities"]
        their_weight = sum(quantities[p] for o in their_chosen for p in o)
        opt_count = int(opt_count)
        opt_weight = float(opt_weight)

        if their_count > opt_count:
            raise SystemExit(
                f"{identifier}: newsup returned {their_count} one-off occurrences but the "
                f"exact maximum is {opt_count}. A traversal cannot beat the optimum of the "
                f"same feasible set, so either the oracle or the constraint mapping is "
                f"wrong. sequence={instance['sequence']} pattern={instance['pattern']} "
                f"max_distance={instance['max_distance']}")

        rows.append({
            "instance_id": identifier,
            "dataset": instance["dataset"],
            "window_length": instance["window_length"],
            "pattern_length": instance["pattern_length"],
            "max_distance": instance["max_distance"],
            "shipped_setting": instance["max_distance"] == SHIPPED_DISTANCE,
            "quantity_arm": instance["quantity_arm"],
            "quantity_cv": round(coefficient_of_variation(quantities), 4),
            "sequence": instance["sequence"],
            "pattern": instance["pattern"],
            "occurrences_enumerated": int(occurrences),
            "maue_count": their_count,
            "opt_count": opt_count,
            "count_agrees": their_count == opt_count,
            "maue_weight": round(their_weight, 6),
            "opt_weight": round(opt_weight, 6),
            "opt_weight_among_max_count": round(float(opt_tied), 6),
            "weight_relative_loss": round((opt_weight - their_weight) / opt_weight, 6)
                                    if opt_weight > 0 else 0.0,
            "weight_optimum_needs_fewer_occurrences": opt_weight > float(opt_tied) + 1e-9,
            "exact_states": int(states),
            "machine_invariant": True,
        })

    if unsolved:
        print(f"UNSOLVED            : {unsolved} (excluded; oracle hit its state budget)")

    control = [r for r in rows if r["quantity_arm"] == "uniform" and r["count_agrees"]]
    bad = [r for r in control if r["weight_relative_loss"] > 1e-9]
    if bad:
        raise SystemExit(
            f"Negative control failed: {len(bad)} of {len(control)} all-ones instances lose "
            f"weight where the count was already optimal. Impossible when every quantity is "
            f"equal; fix the harness before reading anything else. First: {bad[0]}")
    print(f"negative control    : {len(control)} all-ones instances, 0 spurious weight loss")

    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S-%f")[:-3]
    run_id = f"SC15_{stamp}"
    run_directory = Path(args.out) / run_id
    run_directory.mkdir(parents=True, exist_ok=True)

    written = run_directory / "raw_results.csv"
    with written.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    if written.stat().st_size == 0:
        raise SystemExit(f"{written} reads back empty; write to local disk and copy it in")

    (run_directory / "run_meta.json").write_text(json.dumps({
        "run_id": run_id,
        "scenario": "SC15",
        "measures": "MAUE-Miner newsup (unmodified) against the exact one-off optimum, on "
                    "count and on internal-utility weight; machine-invariant",
        "baseline": "MAUE-Miner (Dong, Liu, Wu, Future Generation Computer Systems, 2025)",
        "conflict_relation": "one-off / position-disjoint on both sides",
        "constraint": "maximum distance between consecutive matched positions; their shipped "
                      f"maxtime=10800 at 600 s per step is {SHIPPED_DISTANCE}",
        "quantities": "THEIRS, read from SDB*_NoExt.txt position by position; the uniform arm "
                      "is the negative control",
        "upstream_sha256": {p.name: sha256_of(p)
                            for p in sorted(list(UPSTREAM.glob("*.py"))
                                            + list(DATASETS.glob("*.txt")))},
        "baseline_interpreter": args.baseline_python,
        "instances_generated": len(instances),
        "instances_reported": len(rows),
        "instances_unsolved": unsolved,
        "seed": args.seed,
        "python_version": platform.python_version(),
        "os_name": platform.system(),
        "started_at": datetime.now(timezone.utc).isoformat(),
    }, indent=2, ensure_ascii=False))

    summarise(rows)
    print(f"run_id={run_id}")
    print(f"raw_results={written}")
    return 0


def summarise(rows: list[dict]) -> None:
    theirs = [r for r in rows if r["quantity_arm"] == "theirs"]
    print()
    print(f"instances reported  : {len(rows)} ({len(theirs)} with their own quantities)")

    print()
    print("COUNT — does their traversal leave occurrences unused?")
    print(f"  {'max_dist':>9} {'m=2':>12} {'m=3':>12}")
    for distance in MAX_DISTANCES:
        cells = []
        for m in PATTERN_LENGTHS:
            subset = [r for r in rows if r["max_distance"] == distance
                      and r["pattern_length"] == m]
            bad = [r for r in subset if not r["count_agrees"]]
            cells.append(f"{len(bad)}/{len(subset)}")
        mark = "  <- theirs" if distance == SHIPPED_DISTANCE else ""
        print(f"  {distance:>9} {cells[0]:>12} {cells[1]:>12}{mark}")

    print()
    print("WEIGHT — their own quantities, count already optimal, so selection alone")
    isolated = [r for r in theirs if r["count_agrees"]]
    print(f"  {'max_dist':>9} {'n':>6} {'loses':>8} {'median':>9} {'p90':>9} {'max':>9}")
    for distance in MAX_DISTANCES:
        subset = [r for r in isolated if r["max_distance"] == distance]
        if not subset:
            continue
        losses = [r["weight_relative_loss"] for r in subset]
        lost = [x for x in losses if x > 1e-9]
        p90 = statistics.quantiles(losses, n=10)[8] if len(losses) >= 10 else max(losses)
        mark = "  <- theirs" if distance == SHIPPED_DISTANCE else ""
        print(f"  {distance:>9} {len(subset):>6} {100.0 * len(lost) / len(subset):>7.1f}% "
              f"{statistics.median(losses):>9.4f} {p90:>9.4f} {max(losses):>9.4f}{mark}")

    print()
    print("  per dataset, at their shipped setting:")
    shipped = [r for r in isolated if r["max_distance"] == SHIPPED_DISTANCE]
    by = defaultdict(list)
    for r in shipped:
        by[r["dataset"]].append(r["weight_relative_loss"])
    for name in sorted(by):
        losses = by[name]
        lost = [x for x in losses if x > 1e-9]
        print(f"    {name:<7} n={len(losses):>4} loses {100.0 * len(lost) / len(losses):>5.1f}% "
              f"median {statistics.median(losses):.4f} max {max(losses):.4f}")

    needs_fewer = [r for r in rows if r["weight_optimum_needs_fewer_occurrences"]]
    print()
    print(f"weight optimum outside the maximum-cardinality class: {len(needs_fewer)}/{len(rows)}")


if __name__ == "__main__":
    raise SystemExit(main())
