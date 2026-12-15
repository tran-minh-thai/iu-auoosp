#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Fit the running time of the exact window program against the states it allocates.

    python3 tools/window_cost_fit.py <window-states dir> <measured traversal-baseline tree> --out <file.tsv>
    python3 tools/window_cost_fit.py --self-test

For each database the measured mean time t (exact-window-dp arm, k = 20, pattern length 4,
span axis) is fitted as t = a + c * s by least squares, where s is the number of states the
window program allocates at that span (from the machine-invariant RunWindowStates tree). Only
spans whose state count is complete (status ok) enter the fit. The output has one row per
(database, span) with the mean and median time, the peak-heap upper bound and the state count,
and one summary row per database (span = "fit") with a in ms, c in ns per state and the number
of points. A fit needs at least two points; with fewer the row says so and carries no a or c.
"""
import argparse
import csv
import glob
import os
import sys


def fit(points):
    """Least squares t = a + c s over [(s, t)]. Returns (a, c) or None."""
    n = len(points)
    if n < 2:
        return None
    ms = sum(s for s, _ in points) / n
    mt = sum(t for _, t in points) / n
    sxx = sum((s - ms) ** 2 for s, _ in points)
    if sxx == 0:
        return None
    c = sum((s - ms) * (t - mt) for s, t in points) / sxx
    return mt - c * ms, c


def load(states_dir, timed_tree):
    states = {}
    for p in sorted(glob.glob(os.path.join(states_dir, "*", "raw_results.csv"))):
        for r in csv.DictReader(open(p, newline="")):
            if r["max_pattern_length"] == "4":
                states[(r["dataset"], int(r["span_max"]))] = r
    timed = {}
    for p in sorted(glob.glob(os.path.join(timed_tree, "**", "traversal-baseline_*", "raw_results.csv"),
                              recursive=True)):
        for r in csv.DictReader(open(p, newline="")):
            if (r["arm"] == "exact-window-dp" and "span-max" in r["axes"] and r["k"] == "20"
                    and r["max_pattern_length"] == "4" and r["size_fraction"] in ("1.0", "1")
                    and r["status"] == "ok"):
                key = (r["dataset"], int(r["span_max"]))
                if key in timed:
                    sys.exit(f"REFUSED: two timed rows for {key}")
                timed[key] = r
    if not states:
        sys.exit(f"REFUSED: no window-states row under {states_dir}")
    if not timed:
        sys.exit(f"REFUSED: no timed exact-window-dp row under {timed_tree}")
    return states, timed


def table(states, timed):
    rows = []
    for d in sorted({d for d, _ in timed}):
        pts = []
        for span in sorted(s for dd, s in timed if dd == d):
            t = timed[(d, span)]
            st = states.get((d, span))
            complete = st is not None and st["status"] == "ok"
            s = int(st["states_allocated_total"]) if complete else None
            mean = float(t["time_mean_ms"])
            if complete:
                pts.append((s, mean))
            rows.append({"dataset": d, "span_max": span, "time_mean_ms": mean,
                         "time_median_ms": float(t["time_median_ms"]),
                         "peak_heap_upper_mb": (float(t["memory_peak_heap_upper_bytes"]) / 1e6
                                                if t["memory_peak_heap_upper_bytes"] else ""),
                         "repetitions": t["time_repetitions"],
                         "states_allocated": s if s is not None else "",
                         "state_count_status": st["status"] if st else "missing",
                         "a_ms": "", "c_ns_per_state": "", "fit_points": ""})
        f = fit(pts)
        rows.append({"dataset": d, "span_max": "fit", "time_mean_ms": "", "time_median_ms": "",
                     "peak_heap_upper_mb": "", "repetitions": "", "states_allocated": "",
                     "state_count_status": "", "a_ms": f[0] if f else "",
                     "c_ns_per_state": f[1] * 1e6 if f else "", "fit_points": len(pts)})
    return rows


def self_test():
    bad = []
    a, c = fit([(0, 5.0), (10, 25.0), (20, 45.0)])
    if abs(a - 5) > 1e-12 or abs(c - 2) > 1e-12:
        bad.append(f"exact line: a={a} c={c}")
    if fit([(1, 1.0)]) is not None:
        bad.append("one point must give no fit")
    # Injected fault: swapping the roles of s and t must change the slope.
    a2, c2 = fit([(5.0, 0), (25.0, 10), (45.0, 20)])
    if abs(c2 - 2) < 1e-9:
        bad.append("swapped axes not detected")
    # Unit check: 1e9 states costing 3000 ms more than 0 states is 3 ns per state.
    states = {("X", 1): {"status": "ok", "states_allocated_total": "0"},
              ("X", 2): {"status": "ok", "states_allocated_total": "1000000000"},
              ("X", 3): {"status": "WORK_BUDGET_EXCEEDED", "states_allocated_total": "5"}}
    timed = {("X", s): {"time_mean_ms": str(m), "time_median_ms": str(m), "memory_peak_heap_upper_bytes": "",
                        "time_repetitions": "5"} for s, m in ((1, 100.0), (2, 3100.0), (3, 9999.0))}
    fr = [r for r in table(states, timed) if r["span_max"] == "fit"][0]
    if fr["fit_points"] != 2 or abs(fr["c_ns_per_state"] - 3.0) > 1e-9:
        bad.append(f"unit or incomplete-count handling: {fr}")
    print("self-test:", "ok" if not bad else f"FAIL {bad}")
    return 0 if not bad else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("states_dir", nargs="?")
    ap.add_argument("timed_tree", nargs="?")
    ap.add_argument("--out")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not (a.states_dir and a.timed_tree and a.out):
        ap.error("states_dir, timed_tree and --out are required")
    rows = table(*load(a.states_dir, a.timed_tree))
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=list(rows[0]), delimiter="\t", lineterminator="\n")
        w.writeheader()
        w.writerows(rows)
    for r in rows:
        if r["span_max"] == "fit":
            print(r["dataset"], "points", r["fit_points"], "a_ms", r["a_ms"], "c_ns", r["c_ns_per_state"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
