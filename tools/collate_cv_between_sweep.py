# SPDX-License-Identifier: MIT
"""Collates the extended cv_between sweep into one citable run.

The sweep is thirty separate ``RunGate`` runs plus a generator manifest. The
question it answers needs them side by side: **does the Jaccard-against-cv_between
curve measured at one alphabet size transfer to another?** Answering that from
thirty directories by eye is how a table drifts away from its data, so the join
happens here, once, and writes a single ``raw_results.csv``.

Three columns carry the whole argument and must never be collapsed into one:

``cv_between_designed``
    the population coefficient of variation of the latent per-item levels — the
    thing the curve is nominally about.
``cv_between_measured``
    what ``quantity_structure`` reports from the generated file. At eight items
    this **understates** the designed value badly, because a sample coefficient of
    variation over eight lognormal draws rarely reaches the tail; at forty
    thousand items with thirteen observations each it **overstates**, because
    within-item sampling noise leaks into the between-item statistic. The two
    directions of error are the reason a curve plotted against the measured value
    at one density cannot be read at another.
``positions_per_item``
    the density that decides which of those two errors dominates.

The degenerate arm, ``cv_between_designed = 0``, is the control that decides
whether the sweep says anything at all. Every item shares one latent level there,
so average utility cannot reorder anything that support does not already order,
and Jaccard should be high. If it is low at large alphabets anyway, then the
metric is saturated by alphabet size and no reading of the curve at that size is
worth anything — that would be the finding, and it has to be reported as such
rather than buried.
"""

from __future__ import annotations

import argparse
import csv
import json
import platform
import statistics
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path


def load_runs(runs_root: Path) -> list[dict]:
    rows = []
    for directory in sorted(runs_root.iterdir()):
        results = directory / "raw_results.csv"
        if not results.exists():
            continue
        if results.stat().st_size == 0:
            raise SystemExit(f"{results} is zero bytes. The Drive mount has done this "
                             f"before; re-run that gate before collating.")
        with results.open() as handle:
            rows.extend(list(csv.DictReader(handle)))
    return rows


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)

    manifest = json.loads(args.manifest.read_text())
    design = {d["dataset"]: d for d in manifest["datasets"]}

    gates = load_runs(args.runs)
    missing = sorted({g["dataset"] for g in gates} - set(design))
    if missing:
        raise SystemExit(f"gate runs reference datasets absent from the manifest: {missing}")
    unrun = sorted(set(design) - {g["dataset"] for g in gates})
    if unrun:
        print(f"WARNING {len(unrun)} generated datasets have no gate run: {unrun}",
              file=sys.stderr)

    rows = []
    for gate in gates:
        d = design[gate["dataset"]]
        rows.append({
            "dataset": gate["dataset"],
            "alphabet_size": d["alphabet_size"],
            "positions_per_item": d["positions_per_item"],
            "total_positions": d["total_positions"],
            "items_observed": d["items_observed"],
            "cv_between_designed": d["cv_between_designed"],
            "cv_between_measured": d["cv_between_measured"],
            "cv_within_measured": d["cv_within_measured"],
            "k": gate["k"],
            "jaccard_topk": gate["jaccard_topk"],
            "kendall_tau_b_over_union": gate["kendall_tau_b_over_union"],
            "intersection_size": gate["intersection_size"],
            "same_top1_pattern": gate["same_top1_pattern"],
            "machine_invariant": True,
        })
    rows.sort(key=lambda r: (r["alphabet_size"], r["cv_between_designed"], int(r["k"])))

    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S-%f")[:-3]
    run_id = f"SC10F-LARGE-ALPHABET_{stamp}"
    directory = args.out / run_id
    directory.mkdir(parents=True, exist_ok=True)

    written = directory / "raw_results.csv"
    with written.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    if written.stat().st_size == 0:
        raise SystemExit(f"{written} reads back empty; write to local disk and copy it in")

    (directory / "run_meta.json").write_text(json.dumps({
        "run_id": run_id,
        "scenario": "SC10F-LARGE-ALPHABET",
        "measures": "top-k agreement between the internal-utility model and the "
                    "quantities-forced-to-one baseline, against cv_between, at five "
                    "alphabet sizes; machine-invariant",
        "why": "SC10(f) was measured at 1,500 positions per item; Yoochoose sits at 33 "
               "and OnlineRetail at 13, so its x-axis was not the same quantity.",
        "generator": manifest["generator"],
        "generated_at": manifest["generated_at"],
        "cv_within_held_at": manifest["cv_within_held_at"],
        "gate_repetitions": 1,
        "timing_columns_unusable": "gates ran at one repetition; only machine-invariant "
                                   "columns may be quoted from this run",
        "python_version": platform.python_version(),
        "os_name": platform.system(),
        "started_at": datetime.now(timezone.utc).isoformat(),
    }, indent=2, ensure_ascii=False))

    summarise(rows)
    print(f"run_id={run_id}")
    print(f"raw_results={written}")
    return 0


def summarise(rows: list[dict]) -> None:
    # Density is a property of the alphabet, not of a particular cell, so it is
    # read once from any row of that alphabet. Deriving it inside the cell loop
    # left it empty whenever the first cell of a row was missing, which crashed
    # the summary on a partially finished sweep — the state this is most often
    # read in.
    density_by_alphabet = {int(r["alphabet_size"]): float(r["positions_per_item"])
                           for r in rows}

    ks = sorted({int(r["k"]) for r in rows})
    for k in ks:
        print()
        print(f"=== Jaccard top-{k} against designed cv_between ===")
        alphabets = sorted({int(r["alphabet_size"]) for r in rows})
        designs = sorted({float(r["cv_between_designed"]) for r in rows})
        print("  " + f"{'|Σ|':>7} {'pos/item':>9} " + "".join(f"{d:>8}" for d in designs))
        for alphabet in alphabets:
            cells = []
            for design in designs:
                match = [r for r in rows
                         if int(r["alphabet_size"]) == alphabet
                         and float(r["cv_between_designed"]) == design
                         and int(r["k"]) == k]
                cells.append(f"{float(match[0]['jaccard_topk']):>8.3f}" if match else f"{'—':>8}")
            print(f"  {alphabet:>7} {density_by_alphabet[alphabet]:>9.1f} " + "".join(cells))

    print()
    print("=== control: designed cv_between = 0 (no between-item structure at all) ===")
    print("  If Jaccard is low here, the metric is saturated by alphabet size and the")
    print("  curve at that size says nothing about cv_between.")
    control = [r for r in rows if float(r["cv_between_designed"]) == 0.0]
    for r in sorted(control, key=lambda r: (int(r["alphabet_size"]), int(r["k"]))):
        print(f"  |Σ|={int(r['alphabet_size']):>6} k={r['k']:>3} "
              f"pos/item={float(r['positions_per_item']):>8.1f} "
              f"jaccard={float(r['jaccard_topk']):.4f} "
              f"tau={float(r['kendall_tau_b_over_union']):+.4f} "
              f"cv_between measured={float(r['cv_between_measured']):.4f}")

    print()
    print("=== designed against measured cv_between, by density ===")
    print("  The same measured value means different underlying structure at different")
    print("  densities, which is why the original curve cannot be read at |Σ| = 16k.")
    by = defaultdict(dict)
    for r in rows:
        by[int(r["alphabet_size"])][float(r["cv_between_designed"])] = \
            float(r["cv_between_measured"])
    designs = sorted({float(r["cv_between_designed"]) for r in rows})
    print("  " + f"{'|Σ|':>7} " + "".join(f"{d:>8}" for d in designs))
    for alphabet in sorted(by):
        print(f"  {alphabet:>7} " + "".join(f"{by[alphabet].get(d, float('nan')):>8.3f}"
                                            for d in designs))


if __name__ == "__main__":
    raise SystemExit(main())
