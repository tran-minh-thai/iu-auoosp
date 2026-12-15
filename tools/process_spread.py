#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Spread of timing ratios across processes, against the interval computed inside one process.

Reads a tree written by run_process_spread.sh: for each database, the same ablation and
certified-ranking runs repeated in several fresh JVMs, labelled p1..pN (and p1sub..pNsub for
the two-arm certified run).

For every ratio cell (database, arm) it prints:
  - the ratio of each process,
  - the geometric mean and the standard deviation of the log-ratio ACROSS processes,
  - the median half-width of the 95% interval computed INSIDE each process,
  - their quotient: above 1 means the in-process interval understates the error.
Then, for certified-item over direct, the 5-arm runs against the 2-arm runs.

    python3 tools/process_spread.py <tree> [<tree> ...]

Several trees are read together: run_process_spread_rest.sh publishes each stage as its own tree.
"""
import csv
import glob
import json
import math
import os
import re
import statistics
import sys


def log_ratio(a, b):
    """Log of mean(a)/mean(b) and its delta-method standard error."""
    mean_a, mean_b = sum(a) / len(a), sum(b) / len(b)
    var_a = sum((x - mean_a) ** 2 for x in a) / max(len(a) - 1, 1)
    var_b = sum((x - mean_b) ** 2 for x in b) / max(len(b) - 1, 1)
    return math.log(mean_a / mean_b), math.sqrt(var_a / len(a) / mean_a ** 2 + var_b / len(b) / mean_b ** 2)


def each(row, key):
    return [float(x) for x in row[key].split(";")]


def load(*trees):
    """{(kind, db): {process: [(arm, log_ratio, se)]}}."""
    cells = {}
    paths = [p for tree in trees for p in glob.glob(os.path.join(tree, "*", "run_meta.json"))]
    for meta_path in paths:
        run_dir = os.path.dirname(meta_path)
        m = re.search(r"_p(\d+)(sub)?$", os.path.basename(run_dir))
        if not m:
            continue
        meta = json.load(open(meta_path, encoding="utf-8"))
        rows = list(csv.DictReader(open(os.path.join(run_dir, "raw_results.csv"), encoding="utf-8-sig")))
        process = int(m.group(1))
        db = meta.get("dataset")
        if meta.get("scenario") == "ablation":
            kind = "ablation"
            out = [(r["flag"] + "=" + r["direction"],) + log_ratio(each(r, "arm_ms_each"), each(r, "reference_ms_each"))
                   for r in rows]
        else:
            kind = "certified-2arms" if m.group(2) else "certified-5arms"
            direct = next(r for r in rows if r["arm"] == "direct")
            out = [(r["arm"],) + log_ratio(each(r, "time_ms_each"), each(direct, "time_ms_each"))
                   for r in rows if r["arm"] != "direct"]
        if process in cells.setdefault((kind, db), {}):
            raise SystemExit(f"two runs of process p{process} for {kind} {db}: {run_dir}")
        cells[(kind, db)][process] = out
    return cells


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    cells = load(*sys.argv[1:])
    if not cells:
        raise SystemExit(f"no labelled run (p1, p2, ...) under {' '.join(sys.argv[1:])}")
    quotients = []
    for (kind, db) in sorted(cells):
        per = cells[(kind, db)]
        procs = sorted(per)
        print(f"\n{kind}  {db}  ({len(procs)} processes)")
        print(f"  {'arm':28s} {'ratio per process':>40s}  {'geo mean':>8s} {'sd across':>9s} {'in-proc hw':>10s} {'quotient':>8s}")
        arms = [a for a, _, _ in per[procs[0]]]
        for arm in arms:
            lrs, ses = [], []
            for p in procs:
                hit = [x for x in per[p] if x[0] == arm]
                if hit:
                    lrs.append(hit[0][1])
                    ses.append(hit[0][2])
            if len(lrs) < 2:
                print(f"  {arm:28s} only {len(lrs)} process: no spread")
                continue
            sd = statistics.stdev(lrs)
            hw = statistics.median(ses) * 1.96
            q = (1.96 * sd) / hw if hw > 0 else float("nan")
            quotients.append((q, kind, db, arm))
            ratios = " ".join(f"{math.exp(x):.3f}" for x in lrs)
            print(f"  {arm:28s} {ratios:>40s}  {math.exp(statistics.mean(lrs)):8.3f} "
                  f"{100 * sd:8.1f}% {100 * hw:9.1f}% {q:8.2f}")
    finite = [q for q in quotients if not math.isnan(q[0])]
    print(f"\ncells: {len(finite)};  across-process 95% half-width over in-process half-width: "
          f"median {statistics.median([q for q, *_ in finite]):.2f}, "
          f"above 1 in {sum(q > 1 for q, *_ in finite)}, above 2 in {sum(q > 2 for q, *_ in finite)}")
    print("\ncertified-item over direct, 5-arm runs against 2-arm runs (geometric mean over processes):")
    pairs = sorted({d for k, d in cells if k == "certified-2arms"})
    if not pairs:
        print("  none: these trees hold no 2-arm run")
    for db in pairs:
        row = []
        for kind in ("certified-5arms", "certified-2arms"):
            per = cells.get((kind, db), {})
            lrs = [x[1] for p in per for x in per[p] if x[0] == "certified-item"]
            row.append((math.exp(statistics.mean(lrs)), statistics.stdev(lrs) if len(lrs) > 1 else float("nan"), len(lrs)))
        (m5, s5, n5), (m2, s2, n2) = row
        both = math.sqrt((s5 ** 2 / n5 if n5 else 0) + (s2 ** 2 / n2 if n2 else 0))
        z = math.log(m5 / m2) / both if both > 0 else float("nan")
        print(f"  {db:12s} 5 arms {m5:.3f} (n={n5})  2 arms {m2:.3f} (n={n2})  difference {100 * (m5 / m2 - 1):+.1f}%  z={z:.1f}")


if __name__ == "__main__":
    main()
