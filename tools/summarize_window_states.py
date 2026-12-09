#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Tabulate RunWindowStates results, and join the measured time and memory of the span axis.

    python3 tools/summarize_window_states.py <window-states dir> [<measured traversal-baseline tree>]

The state-count listing is machine-invariant. The measured listing, printed only when a measured
tree is given, copies time and memory of the exact-window-dp arm at the reference k of 20 and the
span values the measured runs contain; it is read from that tree and is valid only as the
measurement machine recorded it.
"""
import csv
import glob
import json
import os
import sys

NAMES = {"baby": "baby", "COV_rna07w": "COV-7h", "COV_rna24w": "COV-24h", "COV_ivtcov": "COV",
         "DNA1_gnomad": "DNA1", "RPL7A_geuv": "RPL7A", "BMS1": "BMS1", "SIGN": "SIGN", "FIFA": "FIFA",
         "ONLINE_RETAIL_II_QTY": "Retail-Q", "ONLINE_RETAIL_II_ALL": "Retail-A"}
ORDER = list(NAMES)


def load_states(root):
    rows = []
    for p in sorted(glob.glob(os.path.join(root, "*", "raw_results.csv"))):
        rows += list(csv.DictReader(open(p, newline="")))
    if not rows:
        sys.exit(f"no window-states run under {root}")
    return rows


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    rows = load_states(sys.argv[1])
    out = []
    out.append("### States of the window program (k = 20, gap [0,2], pattern length 4 unless stated)")
    out.append("")
    out.append("| Database | span max | status | windows | max b | windows at cap | states allocated | live | live share |")
    out.append("|---|---|---|---|---|---|---|---|---|")
    for d in ORDER:
        for r in sorted((x for x in rows if x["dataset"] == d and x["max_pattern_length"] == "4"),
                        key=lambda x: int(x["span_max"])):
            alloc, live = int(r["states_allocated_total"]), int(r["states_live_total"])
            out.append("| %s | %s | %s | %s | %s | %s | %s | %s | %.1f%% |" % (
                NAMES[d], r["span_max"], r["status"], r["windows"], r["max_tracked_positions"],
                r["windows_at_cap"], f"{alloc:,}", f"{live:,}", 100 * live / alloc if alloc else 0))
    out.append("")
    out.append("### Pattern length at span max 8")
    out.append("")
    out.append("| Database | length | windows | max b | states allocated | live | candidates | selector calls |")
    out.append("|---|---|---|---|---|---|---|---|")
    for d in ORDER:
        for r in sorted((x for x in rows if x["dataset"] == d and x["span_max"] == "8"),
                        key=lambda x: int(x["max_pattern_length"])):
            out.append("| %s | %s | %s | %s | %s | %s | %s | %s |" % (
                NAMES[d], r["max_pattern_length"], r["windows"], r["max_tracked_positions"],
                f"{int(r['states_allocated_total']):,}", f"{int(r['states_live_total']):,}",
                r["candidates_generated"], r["selector_calls"]))
    cap_rows = [r for r in rows if r["status"] == "CAP_EXCEEDED"]
    out.append("")
    out.append(f"Settings: {len(rows)}; refused at the cap: {len(cap_rows)}; "
               f"stopped by the work budget: {sum(r['status'] == 'WORK_BUDGET_EXCEEDED' for r in rows)}; "
               f"windows exactly at the cap in completed runs: "
               f"{sum(int(r['windows_at_cap']) for r in rows if r['status'] == 'ok')}.")
    # The invariant tree holds no time or memory, so summary.md is written before the measured
    # table is appended; that table goes to the screen only.
    with open(os.path.join(sys.argv[1], "summary.md"), "w") as f:
        f.write("\n".join(out) + "\n")
    if len(sys.argv) > 2:
        out.append("")
        out.append("### Measured time and memory of the exact program along the span maximum (k = 20, length 4)")
        out.append("")
        out.append("| Database | span max | median ms | peak heap upper bound (MB) | repetitions |")
        out.append("|---|---|---|---|---|")
        seen = {}
        for p in sorted(glob.glob(os.path.join(sys.argv[2], "**", "traversal-baseline_*", "raw_results.csv"),
                                  recursive=True)):
            for r in csv.DictReader(open(p, newline="")):
                if (r["arm"] == "exact-window-dp" and "span-max" in r["axes"] and r["k"] == "20"
                        and r["size_fraction"] in ("1.0", "1") and r["status"] == "ok"):
                    seen[(r["dataset"], int(r["span_max"]))] = r
        for d in ORDER:
            for span in sorted(s for (dd, s) in seen if dd == d):
                r = seen[(d, span)]
                out.append("| %s | %d | %s | %s | %s |" % (
                    NAMES[d], span, r["time_median_ms"][:9],
                    "%.0f" % (float(r["memory_peak_heap_upper_bytes"]) / 1e6) if r["memory_peak_heap_upper_bytes"] else "",
                    r["time_repetitions"]))
    print("\n".join(out) + "\n")


main()
