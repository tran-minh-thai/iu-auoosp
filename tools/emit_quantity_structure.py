# SPDX-License-Identifier: MIT
"""Writes the quantity-structure columns of the dataset table as a standard raw result.

Why this exists. The two coefficients of variation were measured with
``quantity_structure`` and dropped into a JSON file beside the run. Every other
number in the project lives in a ``raw_results.csv`` with a ``run_meta.json``
next to it, and the number-tracing check only reads that format — so the moment
that check was finally run, both columns of the dataset table came back as untraceable. They
were measured; they just were not stored where the tracing tool looks.

A number that cannot be traced by the tool built to trace numbers is, for the
purposes of the paper, not measured. This script puts them in the same format as
everything else.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import platform
import sys
from datetime import datetime, timezone
from pathlib import Path

# Run as a script from tools/, so the sibling modules are imported by path.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from datagen import quantity_structure  # noqa: E402
from dataset_regime import describe, read_internal  # noqa: E402


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("datasets", nargs="+",
                        help="name=path/to/base (the .seq suffix is implied)")
    parser.add_argument("--out", required=True, type=Path,
                        help="run directory to create")
    args = parser.parse_args(argv)

    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S-%f")[:-3]
    run_id = f"QUANTITY-STRUCTURE_{stamp}"
    run_directory = Path(args.out) / run_id
    if (run_directory / "run_meta.json").exists():
        print(f"A run already exists at {run_directory}", file=sys.stderr)
        return 2
    run_directory.mkdir(parents=True, exist_ok=True)

    rows = []
    for spec in args.datasets:
        name, _, base = spec.partition("=")
        path = Path(base + ".seq")
        structure = quantity_structure(path)
        regime = describe(name, read_internal(path))
        rows.append({
            "run_id": run_id,
            "scenario": "QUANTITY-STRUCTURE",
            "dataset": name,
            "source": str(path),
            "source_sha256": sha256_of(path),
            "sequences": regime["sequences"],
            "total_positions": regime["total_positions"],
            "avg_length": regime["avg_length"],
            "alphabet_size": regime["alphabet_size"],
            "distinct_items_with_quantities": structure["distinct_items"],
            "repeated_position_ratio": regime["repeated_position_ratio"],
            "same_item_pairs_per_sequence": regime["same_item_pairs_per_sequence"],
            "cv_within_items_mean": structure["cv_within_items_mean"],
            "cv_between_item_means": structure["cv_between_item_means"],
            "machine_invariant": True,
        })

    header = list(rows[0].keys())
    with (run_directory / "raw_results.csv").open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=header)
        writer.writeheader()
        writer.writerows(rows)

    # Read back before declaring success: the project directory sits on a Google
    # Drive mount that has twice accepted writes and then left a zero-byte file.
    written = (run_directory / "raw_results.csv")
    if written.stat().st_size == 0:
        print(f"{written} reads back empty; write to local disk and copy in", file=sys.stderr)
        return 3

    (run_directory / "run_meta.json").write_text(json.dumps({
        "run_id": run_id,
        "scenario": "QUANTITY-STRUCTURE",
        "measures": "cv_within and cv_between per dataset; machine-invariant",
        "python_version": platform.python_version(),
        "os_name": platform.system(),
        "started_at": datetime.now(timezone.utc).isoformat(),
    }, indent=2, ensure_ascii=False))

    print(f"run_id={run_id}")
    for row in rows:
        print(f"  {row['dataset']:<14} cv_within={row['cv_within_items_mean']:.4f} "
              f"cv_between={row['cv_between_item_means']:.4f}")
    print(f"raw_results={written}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
