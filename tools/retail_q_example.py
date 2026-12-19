#!/usr/bin/env python3
"""Trace the top patterns of Retail-Q back to the rows of UCI Online Retail II.

Inputs:
  --source       online_retail_II.xlsx (UCI dataset 502, both sheets)
  --sequences    datasets/ONLINE_RETAIL_II_QTY.seq; the rebuild below must reproduce it line by line
  --contributions a run directory of `RunQuantityUncertainty --contributions --dump-positions`
  --ranking      results-invariant/ranking_export_2026-12-08 (universe.csv of the database and of
                 the 20 line-order permutations)
  --ranks        ranks (with internal utility) to report, e.g. 1-10

The rebuild follows the construction of ONLINE_RETAIL_II_QTY: rows with a customer, not a
cancellation invoice (C...), quantity > 0 and price > 0; ordered by customer, invoice date and
invoice number with the source row order kept inside an invoice; one sequence per customer with at
least two positions. A position of a selected occurrence is mapped back to its source row, which
gives its invoice, its description, and whether a later cancellation line of the same customer,
item and quantity exists.

Writes retail_q_example.json into the contributions run directory and prints a summary.
"""
import argparse
import collections
import csv
import glob
import json
import os
import statistics
import sys


def rebuild(source):
    import pandas as pd
    book = pd.ExcelFile(source)
    raw = pd.concat([pd.read_excel(book, sheet_name=s) for s in book.sheet_names], ignore_index=True)
    raw["StockCode"] = raw["StockCode"].astype(str).str.strip().str.upper()
    with_customer = raw.loc[~raw["Customer ID"].isna()]
    cancel = with_customer["Invoice"].astype(str).str.upper().str.startswith("C")
    cancellations = with_customer.loc[cancel]
    kept = with_customer.loc[~cancel]
    kept = kept.loc[kept["Quantity"] > 0]
    kept = kept.loc[kept["Price"] > 0]
    kept = kept.sort_values(["Customer ID", "InvoiceDate", "Invoice"], kind="mergesort")
    codes = {c: i + 1 for i, c in enumerate(sorted(kept.groupby("StockCode")["Price"].median().index))}
    rows = []
    for customer, group in kept.groupby("Customer ID", sort=True):
        if len(group) >= 2:
            rows.append((customer, group))
    descriptions = raw.groupby("StockCode")["Description"].agg(
        lambda s: s.dropna().astype(str).mode().iloc[0] if s.dropna().size else "")
    cancelled = collections.defaultdict(list)
    for r in cancellations.itertuples():
        cancelled[(r[cancellations.columns.get_loc("Customer ID") + 1], r.StockCode, -float(r.Quantity))].append(
            r.InvoiceDate)
    return codes, rows, descriptions, cancelled


def universe_ranks(path, pattern):
    for r in csv.DictReader(open(path, encoding="utf-8")):
        if r["k"] == "100" and r["pattern"] == pattern:
            return r["rank_with_quantities"] or None, r["rank_quantities_one"] or None
    return None, None


def main(argv):
    ps = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ps.add_argument("--source", required=True)
    ps.add_argument("--sequences", required=True)
    ps.add_argument("--contributions", required=True)
    ps.add_argument("--ranking", required=True)
    ps.add_argument("--ranks", default="1-10")
    ps.add_argument("--utilities", help="the .util file of the database; adds the share of utility on purchase "
                                        "lines that a later cancellation of the same customer, item and quantity "
                                        "reverses")
    a = ps.parse_args(argv[1:])
    lo, _, hi = a.ranks.partition("-")
    wanted = [str(r) for r in range(int(lo), int(hi or lo) + 1)]

    codes, rows, descriptions, cancelled = rebuild(a.source)
    stock = {v: c for c, v in codes.items()}
    mine = [" ".join(f"{codes[str(r.StockCode)]}:{float(r.Quantity):g}" for r in g.itertuples()) for _, g in rows]
    repo = [line.rstrip("\n") for line in open(a.sequences, encoding="utf-8") if line.strip()]
    same = sum(x == y for x, y in zip(mine, repo))
    if len(mine) != len(repo) or same != len(repo):
        print(f"REFUSED: rebuild gives {len(mine)} sequences, {same} identical to the {len(repo)} of {a.sequences}")
        return 1

    contributions = {r["rank"]: r for r in csv.DictReader(open(os.path.join(a.contributions, "contributions.csv")))}
    positions = collections.defaultdict(list)
    for r in csv.DictReader(open(os.path.join(a.contributions, "positions.csv"))):
        positions[r["rank"]].append(r)
    universe = glob.glob(os.path.join(a.ranking, "databases", "ONLINE_RETAIL_II_QTY", "*", "universe.csv"))
    if len(universe) != 1:
        print(f"REFUSED: expected one universe.csv for ONLINE_RETAIL_II_QTY, found {len(universe)}")
        return 1
    permutations = {}
    for path in sorted(glob.glob(os.path.join(a.ranking, "retail_q_permutations", "perm*", "*", "universe.csv"))):
        permutations.setdefault(path.split(os.sep)[-3], []).append(path)

    report = {"sequences_rebuilt": len(mine), "sequences_identical": same, "patterns": []}
    # A purchase line counts as reversed when the same customer has a cancellation line of the same
    # item and the same quantity at or after the purchase time. Retail-Q keeps such lines: the build
    # drops cancellation rows without netting them against the purchases they cancel.
    reversed_rows = set()
    for index, (customer, group) in enumerate(rows):
        for position, row in enumerate(group.itertuples()):
            if any(t >= row.InvoiceDate for t in cancelled.get((customer, row.StockCode, float(row.Quantity)), [])):
                reversed_rows.add((index, position))
    positions_total = sum(len(g) for _, g in rows)
    report["positions_total"] = positions_total
    report["positions_reversed"] = len(reversed_rows)
    if a.utilities:
        unit = {}
        for line in open(a.utilities, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                item, value = line.split()[:2]
                unit[int(item)] = float(value)
        weight = {}
        for index, (_, group) in enumerate(rows):
            for position, row in enumerate(group.itertuples()):
                weight[(index, position)] = float(row.Quantity) * unit[codes[str(row.StockCode)]]
        total = sum(weight.values())
        largest = sorted(weight, key=weight.get, reverse=True)[:2]
        report["utility_share_reversed"] = sum(weight[k] for k in reversed_rows) / total
        report["largest_two_lines"] = [{
            "sequence_index": k[0], "position": k[1], "invoice": str(rows[k[0]][1].iloc[k[1]].Invoice),
            "stock_code": str(rows[k[0]][1].iloc[k[1]].StockCode), "quantity": float(rows[k[0]][1].iloc[k[1]].Quantity),
            "reversed": k in reversed_rows, "utility_share": weight[k] / total} for k in largest]
    for rank in wanted:
        c = contributions[rank]
        occurrences = collections.defaultdict(list)
        for p in positions[rank]:
            occurrences[(int(p["sequence_index"]), p["occurrence"])].append(p)
        invoices, within, cancelled_positions = set(), 0, 0
        w_reversed = sum(float(p["w"]) for p in positions[rank]
                         if (int(p["sequence_index"]), int(p["position"])) in reversed_rows)
        for (index, _), ps_ in occurrences.items():
            customer, group = rows[index]
            source_rows = [group.iloc[int(p["position"])] for p in ps_]
            for row, p in zip(source_rows, ps_):
                if codes[str(row.StockCode)] != int(p["item"]) or float(row.Quantity) != float(p["quantity"]):
                    print(f"REFUSED: position {p['position']} of sequence {index} does not map to its source row")
                    return 1
                if any(t >= row.InvoiceDate for t in cancelled.get((customer, row.StockCode, float(row.Quantity)), [])):
                    cancelled_positions += 1
            these = {str(row.Invoice) for row in source_rows}
            invoices |= these
            within += len(these) == 1
        first = collections.Counter(min(ps_, key=lambda p: int(p["position"]))["item"] for ps_ in occurrences.values())
        order = sorted({int(p["item"]) for p in positions[rank]}, key=lambda i: -first.get(str(i), 0))
        quantities = [float(p["quantity"]) for p in positions[rank]]
        w = [float(p["w"]) for p in positions[rank]]
        with_iu, without_iu = universe_ranks(universe[0], c["pattern"])
        perm = {name: sorted({universe_ranks(p, c["pattern"])[0] for p in paths}, key=str)
                for name, paths in permutations.items()}
        report["patterns"].append({
            "rank": int(rank), "pattern": c["pattern"], "au": float(c["au"]),
            "items_by_first_position": [{"item": i, "stock_code": stock[i], "description": descriptions.get(stock[i], "")}
                                        for i in order],
            "rank_with_internal_utility_top100": with_iu, "rank_quantities_one_top100": without_iu,
            "selected_occurrences": len(occurrences), "positions": len(quantities),
            "sequences": int(c["sequences_used"]), "quantity_min": min(quantities), "quantity_max": max(quantities),
            "quantity_median": statistics.median(quantities), "largest_share": max(w) / sum(w),
            "occurrences_within_one_invoice": within, "distinct_invoices": len(invoices),
            "positions_with_later_exact_cancellation": cancelled_positions,
            "share_of_utility_on_reversed_lines": w_reversed / sum(w),
            "permutation_ranks_top100": perm,
        })
    with open(os.path.join(a.contributions, "retail_q_example.json"), "w", encoding="utf-8") as fh:
        json.dump(report, fh, indent=1, default=str)
    print(f"rebuild: {same}/{len(repo)} sequences identical")
    print(f"positions reversed by a later cancellation: {len(reversed_rows)}/{positions_total}"
          + (f", utility share {report['utility_share_reversed']:.4f}" if a.utilities else ""))
    for line in report.get("largest_two_lines", []):
        print(f"largest line: invoice {line['invoice']} item {line['stock_code']} quantity {line['quantity']:g} "
              f"reversed {line['reversed']} share {line['utility_share']:.4f}")
    resting = [p["rank"] for p in report["patterns"] if p["share_of_utility_on_reversed_lines"] > 0.5]
    print(f"patterns with more than half their utility on reversed lines: {len(resting)}/{len(report['patterns'])} "
          f"ranks {resting}")
    for p in report["patterns"]:
        absent = sum(1 for v in p["permutation_ranks_top100"].values() if v == [None])
        print(f"rank {p['rank']:>2} {p['pattern']:<14} AU {p['au']:.2f} occ {p['selected_occurrences']:>3} "
              f"seq {p['sequences']:>3} q {p['quantity_min']:g}..{p['quantity_max']:g} share {p['largest_share']:.4f} "
              f"in-one-invoice {p['occurrences_within_one_invoice']}/{p['selected_occurrences']} "
              f"invoices {p['distinct_invoices']} cancelled-pos {p['positions_with_later_exact_cancellation']}/"
              f"{p['positions']} rev-share {p['share_of_utility_on_reversed_lines']:.4f} flat-rank {p['rank_quantities_one_top100']} "
              f"perm-absent {absent}/{len(p['permutation_ranks_top100'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
