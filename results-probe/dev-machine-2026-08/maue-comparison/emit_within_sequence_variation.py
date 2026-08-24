"""Emits the within-sequence utility variation of MAUE-Miner's data as a run.

Why this exists. Đ20 rests on a contrast: the paper's worked examples hold utility
constant per event type inside each sequence — the degenerate case where occurrence
choice cannot matter — while the experimental data does not. The second half of
that contrast is a measurement, and it was first produced by an ad-hoc one-liner.

``verify_numbers`` did not flag those figures as untraceable, which is worse than
if it had: the same tool reported spurious clean results three times earlier in
this project, and a number that happens to escape the check is not the same as a
number the check confirmed. The rule already applied to table 1.4 applies here —
a number that cannot be traced by the tool built to trace numbers is, for the
purposes of the paper, not measured. This puts it in the same format as everything
else so the check has something real to read.

What is counted: for each sequence and each event type occurring in it, the number
of distinct utility values that event type takes **within that one sequence**. A
count above one means two occurrences of the same episode inside that sequence can
carry different weight, which is exactly the condition under which the choice of
occurrence set changes the reported average utility.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import platform
import statistics
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
DATASETS = HERE.parents[1] / "third_party" / "maue" / "DataSets"


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def measure(name: str) -> dict:
    events = [l.strip() for l in (DATASETS / f"{name}.txt").read_text().splitlines() if l.strip()]
    digits = [l.strip() for l in (DATASETS / f"{name}_NoExt.txt").read_text().splitlines() if l.strip()]
    if len(events) != len(digits):
        raise SystemExit(f"{name}: {len(events)} event lines but {len(digits)} utility lines")

    pairs = 0
    varying = 0
    distinct_counts = []
    for index, (sequence, utility) in enumerate(zip(events, digits)):
        if len(sequence) != len(utility):
            raise SystemExit(f"{name} line {index}: {len(sequence)} events, {len(utility)} digits")
        by_type: dict[str, set[str]] = defaultdict(set)
        for event, value in zip(sequence, utility):
            by_type[event].add(value)
        for values in by_type.values():
            pairs += 1
            distinct_counts.append(len(values))
            if len(values) > 1:
                varying += 1

    return {
        "dataset": name,
        "sequences": len(events),
        "total_positions": sum(len(s) for s in events),
        "sequence_event_type_pairs": pairs,
        "pairs_with_more_than_one_value": varying,
        "share_varying_within_sequence": round(varying / pairs, 4),
        "mean_distinct_values_per_pair": round(statistics.fmean(distinct_counts), 4),
        "max_distinct_values_per_pair": max(distinct_counts),
        "machine_invariant": True,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=HERE.parent)
    args = parser.parse_args(argv)

    names = [f"SDB{n}" for n in range(2, 9)]
    rows = [measure(name) for name in names]

    total_pairs = sum(r["sequence_event_type_pairs"] for r in rows)
    total_varying = sum(r["pairs_with_more_than_one_value"] for r in rows)
    rows.append({
        "dataset": "ALL",
        "sequences": sum(r["sequences"] for r in rows),
        "total_positions": sum(r["total_positions"] for r in rows),
        "sequence_event_type_pairs": total_pairs,
        "pairs_with_more_than_one_value": total_varying,
        "share_varying_within_sequence": round(total_varying / total_pairs, 4),
        "mean_distinct_values_per_pair": "",
        "max_distinct_values_per_pair": max(r["max_distinct_values_per_pair"] for r in rows),
        "machine_invariant": True,
    })

    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S-%f")[:-3]
    run_id = f"MAUE-UTILITY-STRUCTURE_{stamp}"
    run_directory = Path(args.out) / run_id
    run_directory.mkdir(parents=True, exist_ok=True)

    written = run_directory / "raw_results.csv"
    with written.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    if written.stat().st_size == 0:
        print(f"{written} reads back empty; write to local disk and copy it in", file=sys.stderr)
        return 3

    (run_directory / "run_meta.json").write_text(json.dumps({
        "run_id": run_id,
        "scenario": "MAUE-UTILITY-STRUCTURE",
        "measures": "distinct utility values per (sequence, event type) in MAUE-Miner's own "
                    "data; machine-invariant",
        "why": "Đ20 — their worked examples hold utility constant per event type within a "
               "sequence, the degenerate case; their experimental data does not. This is the "
               "second half of that contrast.",
        "source": "MAUE-Miner DataSets, wuc567/Pattern-Mining, downloaded 2026-08-09",
        "source_sha256": {p.name: sha256_of(p) for p in sorted(DATASETS.glob("*.txt"))},
        "python_version": platform.python_version(),
        "os_name": platform.system(),
        "started_at": datetime.now(timezone.utc).isoformat(),
    }, indent=2, ensure_ascii=False))

    print(f"run_id={run_id}")
    for row in rows:
        print(f"  {row['dataset']:<6} pairs={row['sequence_event_type_pairs']:>5} "
              f"varying={row['share_varying_within_sequence']:.4f} "
              f"mean_distinct={row['mean_distinct_values_per_pair']}")
    print(f"raw_results={written}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
