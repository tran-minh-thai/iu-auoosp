#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Pool the per-threshold rows of RunSelectorLadder into one row per database, arm and reference.

    python3 tools/summarize_selector_ladder.py <results-dir> [--check-against <threshold-miss-dir> ...]

Columns: admitted/missed are summed over the thresholds (the pooled rate of the threshold
table); max_share is the largest per-threshold missed share over thresholds that admit at
least MIN_SAMPLE patterns; pool_shortfall_mean is the mean relative AU shortfall over the
whole pool. With --check-against, the queue-traversal and interval-greedy rows against the
exact selector are compared with the earlier threshold-miss runs of the same selector, and
the number of compared and differing (database, selector) pairs is printed.
"""
import collections
import csv
import glob
import json
import os
import sys

MIN_SAMPLE = 20
SELECTOR_OF_ARM = {"queue-traversal": "QUEUE_TRAVERSAL", "interval-greedy": "INTERVAL_EARLIEST_FINISH"}


def read_runs(root):
    runs = []
    for path in sorted(glob.glob(os.path.join(root, "*", "raw_results.csv"))):
        rows = list(csv.DictReader(open(path, newline="")))
        meta = json.load(open(os.path.join(os.path.dirname(path), "run_meta.json")))
        runs.append((os.path.basename(os.path.dirname(path)), meta, rows))
    return runs


def summarize(runs):
    out = []
    for run_id, meta, rows in runs:
        by = collections.defaultdict(list)
        for r in rows:
            by[(r["arm"], r["reference"])].append(r)
        for (arm, ref), xs in by.items():
            admitted = sum(int(r["admitted_reference"]) for r in xs)
            missed = sum(int(r["missed"]) for r in xs)
            shares = [float(r["missed_share"]) for r in xs if int(r["admitted_reference"]) >= MIN_SAMPLE]
            out.append({
                "dataset": meta["dataset"], "run_id": run_id, "constraints": meta["constraints"],
                "sequences_used": meta["sequences_used"], "arm": arm, "reference": ref,
                "thresholds": len(xs), "admitted_reference": admitted, "missed": missed,
                "pooled_missed_share": missed / admitted if admitted else 0.0,
                "max_share": max(shares) if shares else "",
                "thresholds_with_min_sample": len(shares),
                "missed_understated_over_half": sum(int(r["missed_understated_over_half"]) for r in xs),
                "pool_size": xs[0]["pool_size"],
                "pool_shortfall_mean": xs[0]["pool_shortfall_mean"],
                "pool_patterns_scored_lower": xs[0]["pool_patterns_scored_lower"],
                "shortfall_mean_over_reference_admitted_mean": sum(
                    float(r["shortfall_mean_over_reference_admitted"]) for r in xs) / len(xs),
            })
    return out


def check_against(summary, dirs):
    old = {}
    for d in dirs:
        for path in glob.glob(os.path.join(d, "*", "raw_results.csv")):
            rows = list(csv.DictReader(open(path, newline="")))
            old[(rows[0]["dataset"], rows[0]["baseline_selector"])] = (
                sum(int(r["patterns_exact"]) for r in rows), sum(int(r["patterns_missed"]) for r in rows))
    compared = differing = 0
    for s in summary:
        key = SELECTOR_OF_ARM.get(s["arm"])
        if s["reference"] != "window-dp" or key is None or (s["dataset"], key) not in old:
            continue
        compared += 1
        if old[(s["dataset"], key)] != (s["admitted_reference"], s["missed"]):
            differing += 1
            print("DIFFERS:", s["dataset"], s["arm"], old[(s["dataset"], key)],
                  (s["admitted_reference"], s["missed"]))
    print(f"compared {compared} (database, selector) pairs with the earlier threshold-miss runs; "
          f"{differing} differ")
    if compared == 0 or differing:
        sys.exit(1)


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    root = sys.argv[1]
    summary = summarize(read_runs(root))
    if not summary:
        sys.exit(f"no selector-ladder run under {root}")
    out = os.path.join(root, "summary_pooled.csv")
    with open(out, "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(summary[0]), lineterminator="\n")
        w.writeheader()
        w.writerows(summary)
    print(f"wrote {out}: {len(summary)} rows")
    if "--check-against" in sys.argv:
        check_against(summary, sys.argv[sys.argv.index("--check-against") + 1:])


main()
