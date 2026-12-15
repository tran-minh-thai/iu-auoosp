#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Count how much of Retail-Q lies inside invoices of several lines.

All rows of one invoice share one timestamp, so the order of items inside an
invoice is the row order of the source file. This tool applies exactly the
filters, sort and sequence split of permute_retail_q.py (seed -1, no
permutation), checks that the result equals the repository's
ONLINE_RETAIL_II_QTY.seq byte for byte, and then reports, over the positions of
the kept sequences, how many invoices have more than one line and what share of
the positions they hold; "over_all_kept_lines" repeats the count before the
sequence-length filter (customers with one line are then still counted).

    python3 tools/retail_q_invoice_profile.py --source <online_retail_II.xlsx> --out <dir>
    python3 tools/retail_q_invoice_profile.py --self-test
"""
import argparse
import hashlib
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from permute_retail_q import build, load  # noqa: E402


def kept_rows(rows):
    """The rows build() keeps, in its order: (customer, timestamp, invoice, code, qty, price)."""
    kept = []
    for r in rows:
        if "G" not in r:
            continue
        inv = r.get("A", "")
        if inv.upper().startswith("C"):
            continue
        if float(r["D"]) <= 0 or float(r["F"]) <= 0:
            continue
        kept.append((float(r["G"]), float(r["E"]), int(float(inv)), r["B"].strip().upper(),
                     float(r["D"]), float(r["F"])))
    kept.sort(key=lambda t: (t[0], t[1], t[2]))
    return kept


def profile(kept, min_length=2):
    """Invoice statistics over the positions of sequences that survive the length filter."""
    per_customer = {}
    for t in kept:
        per_customer.setdefault(t[0], []).append(t)
    groups = {}
    positions = 0
    for rows in per_customer.values():
        if len(rows) < min_length:
            continue
        positions += len(rows)
        for t in rows:
            key = t[:3]
            groups[key] = groups.get(key, 0) + 1
    multi = {k: n for k, n in groups.items() if n > 1}
    in_multi = sum(multi.values())
    return {
        "positions": positions,
        "invoices": len(groups),
        "invoices_with_several_lines": len(multi),
        "positions_in_invoices_with_several_lines": in_multi,
        "share_positions_in_invoices_with_several_lines": in_multi / positions if positions else None,
        "largest_invoice_lines": max(groups.values()) if groups else 0,
    }


def self_test():
    rows = [  # customer G, timestamp E, invoice A, code B, qty D, price F
        {"G": "1", "E": "10", "A": "100", "B": "a", "D": "1", "F": "1"},
        {"G": "1", "E": "10", "A": "100", "B": "b", "D": "2", "F": "1"},
        {"G": "1", "E": "11", "A": "101", "B": "c", "D": "1", "F": "1"},
        {"G": "2", "E": "12", "A": "102", "B": "a", "D": "1", "F": "1"},   # customer of length 1: dropped
        {"G": "3", "E": "13", "A": "C103", "B": "a", "D": "1", "F": "1"},  # cancellation
        {"A": "104", "E": "14", "B": "a", "D": "1", "F": "1"},             # no customer
    ]
    p = profile(kept_rows(rows))
    want = {"positions": 3, "invoices": 2, "invoices_with_several_lines": 1,
            "positions_in_invoices_with_several_lines": 2, "largest_invoice_lines": 2}
    bad = {k: (p[k], v) for k, v in want.items() if p[k] != v}
    # The kept rows must give the same sequences as build(): positions agree.
    seq_text, _ = build(rows, -1)
    n_build = sum(len(line.split()) for line in seq_text.splitlines())
    if n_build != p["positions"]:
        bad["positions_vs_build"] = (p["positions"], n_build)
    # Injected fault: a filter that keeps the single-row customer must change the count.
    p2 = profile(kept_rows(rows), min_length=1)
    if p2["positions"] == p["positions"]:
        bad["injected_min_length_not_caught"] = True
    print("self-test:", "ok" if not bad else f"FAIL {bad}")
    return 0 if not bad else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--source")
    ap.add_argument("--out")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.source or not a.out:
        ap.error("--source and --out are required")
    root = os.path.dirname(HERE)
    rows = load(a.source)
    seq_text, _ = build(rows, -1)
    repo_seq = open(os.path.join(root, "datasets", "ONLINE_RETAIL_II_QTY.seq"), encoding="utf-8").read()
    if seq_text != repo_seq:
        print("REFUSED: rebuilt sequences differ from datasets/ONLINE_RETAIL_II_QTY.seq", file=sys.stderr)
        return 1
    p = profile(kept_rows(rows))
    n_seq = sum(len(line.split()) for line in seq_text.splitlines())
    if n_seq != p["positions"]:
        print(f"REFUSED: {p['positions']} profiled positions, {n_seq} in the sequence file", file=sys.stderr)
        return 1
    with open(a.source, "rb") as fh:
        src_sha = hashlib.sha256(fh.read()).hexdigest()
    with open(os.path.abspath(__file__), "rb") as fh:
        tool_sha = hashlib.sha256(fh.read()).hexdigest()
    lines = profile(kept_rows(rows), min_length=1)
    out = dict(p, source_sha256=src_sha, tool_sha256=tool_sha,
               over_all_kept_lines={k: lines[k] for k in sorted(lines)},
               sequence_file_matches_repository=True,
               command="python3 tools/retail_q_invoice_profile.py --source <online_retail_II.xlsx> --out <dir>")
    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, "invoice_profile.json"), "w", encoding="utf-8", newline="\n") as fh:
        json.dump(out, fh, indent=1, sort_keys=True)
        fh.write("\n")
    print(json.dumps(out, indent=1, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
