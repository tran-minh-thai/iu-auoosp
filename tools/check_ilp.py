# SPDX-License-Identifier: MIT
"""Independent ILP check for the exactness experiment.

Reads the instances the Java run exported and re-solves each one with the
integer program of :mod:`oracle_ilp`. The point is independence: a second
enumerator written in the same language, sharing the same occurrence classes and
the same helpers, would agree with the first for reasons that have nothing to do
with either being right. A different language, a different formulation (weighted
set packing stated directly, one binary variable per occurrence and one
constraint per position) and a different solver do not share those reasons.

Also reports the integrality gap of the linear relaxation. That number is not
decoration either: the open case of the complexity question is m >= 3 with
unbounded span, where the general problem is weighted m-set packing, and how far
the LP sits above the integer optimum on *ordered* instances is evidence about
how much the ordering constraint actually buys.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

# Run as a script from tools/, so the sibling modules are imported by path.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from oracle_ilp import OccurrenceInstance, solve_exact  # noqa: E402


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instances", required=True, type=Path,
                        help="ilp_instances.jsonl written by iuauoosp.cli.RunCorrectness")
    parser.add_argument("--out", type=Path, default=None,
                        help="where to write ilp_check.csv (defaults beside the instances)")
    args = parser.parse_args(argv)

    rows = []
    disagreements = []
    solver_name = None
    for line in args.instances.read_text().splitlines():
        if not line.strip():
            continue
        record = json.loads(line)
        instance = OccurrenceInstance(
            positions=[tuple(p) for p in record["positions"]],
            utilities=[float(u) for u in record["utilities"]],
        )
        result = solve_exact(instance, with_relaxation=True)
        solver_name = result.solver
        java_optimum = float(record["java_optimum"])
        agrees = abs(result.optimum - java_optimum) < 1e-6
        if not agrees:
            disagreements.append((record["setting"], java_optimum, result.optimum))
        rows.append({
            "setting": record["setting"],
            "occurrences": len(instance.positions),
            "java_optimum": java_optimum,
            "ilp_optimum": result.optimum,
            "agrees": agrees,
            "lp_relaxation": result.lp_relaxation,
            "integrality_gap": result.integrality_gap,
            "solver": result.solver,
        })

    if not rows:
        print("no instances found", file=sys.stderr)
        return 2

    destination = args.out or args.instances.with_name("ilp_check.csv")
    header = list(rows[0].keys())
    with destination.open("w") as handle:
        handle.write(",".join(header) + "\n")
        for row in rows:
            handle.write(",".join("" if row[k] is None else str(row[k]) for k in header) + "\n")

    gaps = [r["integrality_gap"] for r in rows if r["integrality_gap"] is not None]
    print(f"instances       : {len(rows)}")
    print(f"solver          : {solver_name}")
    print(f"disagreements   : {len(disagreements)}")
    for setting, java, ilp in disagreements[:5]:
        print(f"   {setting}: java={java} ilp={ilp}")
    if gaps:
        gaps_sorted = sorted(gaps)
        print(f"integrality gap : min {min(gaps):.4f}  "
              f"median {gaps_sorted[len(gaps_sorted) // 2]:.4f}  max {max(gaps):.4f}")
        print(f"   fractional LP optima (gap > 1): "
              f"{sum(1 for g in gaps if g > 1 + 1e-9)} / {len(gaps)}")
    print(f"written         : {destination}")
    return 1 if disagreements else 0


if __name__ == "__main__":
    raise SystemExit(main())
