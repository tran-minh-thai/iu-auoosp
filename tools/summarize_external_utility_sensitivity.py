# SPDX-License-Identifier: MIT
"""Collect the runs of run_external_utility_sensitivity.sh into one long table.

Reads, per database and variant, the dataset-profile row (quantity CV, roughness) and
the ranking-export rows (Jaccard and Kendall tau-b between the full-model ranking and
the quantities-forced-to-one ranking at each k). Writes ``summary.csv`` with one row
per (database, variant, k) and the change against the original, and prints a compact
view. Exits non-zero when a database has no original run or a variant has fewer k rows
than the original (a vacuous comparison must not read as agreement).
"""

from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path


def read_rows(path: Path) -> list[dict]:
    with path.open(newline="") as handle:
        return list(csv.DictReader(handle))


def collect(root: Path):
    rows = []
    problems = []
    for database in sorted(p for p in (root / "runs").iterdir() if p.is_dir()):
        variants = {}
        for variant in sorted(p for p in database.iterdir() if p.is_dir()):
            table = list(variant.glob("table/*/raw_results.csv"))
            ranking = list(variant.glob("ranking/*/raw_results.csv"))
            if len(table) != 1 or len(ranking) != 1:
                problems.append(f"{database.name}/{variant.name}: expected one table and one "
                                f"ranking file, found {len(table)} and {len(ranking)}")
                continue
            profile = read_rows(table[0])[0]
            variants[variant.name] = (profile, read_rows(ranking[0]))
        if "original" not in variants:
            problems.append(f"{database.name}: no original run")
            continue
        base_profile, base_rank = variants["original"]
        base_by_k = {r["k"]: r for r in base_rank}
        for name, (profile, ranking) in variants.items():
            by_k = {r["k"]: r for r in ranking}
            if set(by_k) != set(base_by_k):
                problems.append(f"{database.name}/{name}: k values {sorted(by_k)} differ "
                                f"from the original {sorted(base_by_k)}")
            for k in sorted(by_k, key=int):
                if k not in base_by_k:
                    continue
                row, base = by_k[k], base_by_k[k]
                rows.append({
                    "database": database.name, "variant": name, "k": k,
                    "quantity_cv": float(profile["quantity_cv_pooled"]),
                    "roughness": float(profile["local_roughness"]),
                    "jaccard": float(row["jaccard_topk"]),
                    "tau_b": float(row["kendall_tau_b_score_over_union"]),
                    "jaccard_original": float(base["jaccard_topk"]),
                    "tau_b_original": float(base["kendall_tau_b_score_over_union"]),
                    "delta_jaccard": float(row["jaccard_topk"]) - float(base["jaccard_topk"]),
                    "delta_tau_b": float(row["kendall_tau_b_score_over_union"])
                    - float(base["kendall_tau_b_score_over_union"]),
                    "delta_quantity_cv": float(profile["quantity_cv_pooled"])
                    - float(base_profile["quantity_cv_pooled"]),
                    "delta_roughness": float(profile["local_roughness"])
                    - float(base_profile["local_roughness"]),
                    "union_size": row["union_size"],
                })
    return rows, problems


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    args = parser.parse_args(argv)
    rows, problems = collect(args.root)
    if rows:
        with (args.root / "summary.csv").open("w", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=list(rows[0]))
            writer.writeheader()
            writer.writerows(rows)
    print(f"{len(rows)} rows, {len({(r['database'], r['variant']) for r in rows})} "
          f"database-variant pairs")
    for row in rows:
        if row["variant"] == "original":
            continue
        print(f"{row['database']:<22s}{row['variant']:<15s}k={row['k']:>3s} "
              f"CV {row['quantity_cv']:.4f} ({row['delta_quantity_cv']:+.4f}) "
              f"rough {row['roughness']:.4f} ({row['delta_roughness']:+.4f}) "
              f"J {row['jaccard']:.3f} ({row['delta_jaccard']:+.3f}) "
              f"tau {row['tau_b']:.3f} ({row['delta_tau_b']:+.3f})")
    for problem in problems:
        print("PROBLEM:", problem, file=sys.stderr)
    return 1 if problems or not rows else 0


if __name__ == "__main__":
    sys.exit(main())
