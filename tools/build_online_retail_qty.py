#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Build a quantitative sequence database from UCI Online Retail II.

Unlike the copy circulating in the HUSPM literature, this keeps the *measured*
Quantity column as the internal utility. The circulating copy replaced it with
values drawn uniformly from 1..6, which is visible in its distribution (each of
the six values takes 16.5-16.8% of all positions) and cannot be retail demand:
real order quantities have their mode at 1 and a tail into the thousands.

ROLE ASSIGNMENT. This is a design decision and can be wrong, so it is stated
here rather than buried in the code:

    what identifies a sequence   Customer ID
    what orders it               InvoiceDate, then Invoice, then row order
    what is an item              StockCode
    internal utility q(x, t)     Quantity          <- measured
    external utility u(x)        Price             <- measured, one value per item

The model requires the external utility to be a property of the item, but Price
varies between transactions of the same StockCode. One value per item is
therefore chosen and the spread it hides is measured and reported, rather than
assumed to be small.

EXCLUSIONS, all counted and reported:

  * rows with no Customer ID          cannot be assigned to a sequence
  * cancellations (Invoice C*)        negative Quantity
  * Quantity <= 0                     the model requires strictly positive
  * Price <= 0                        would make U(P) zero and omega undefined
"""
import argparse
import collections
import hashlib
import json
import pathlib
import statistics
import sys


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", required=True, help="online_retail_II.xlsx")
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--name", default="ONLINE_RETAIL_II_QTY")
    parser.add_argument("--min-length", type=int, default=2,
                        help="drop sequences shorter than this; a sequence of one "
                             "position carries no order and no occurrence conflict")
    args = parser.parse_args()

    import pandas as pd

    out = pathlib.Path(args.out_dir)
    out.mkdir(parents=True, exist_ok=True)

    frames = []
    excel = pd.ExcelFile(args.source)
    for sheet in excel.sheet_names:
        frames.append(pd.read_excel(excel, sheet_name=sheet))
    raw = pd.concat(frames, ignore_index=True)
    # StockCode mixes integers and strings in the source ("10002" and 10002 both
    # occur), so normalise once here; leaving it mixed silently splits one item in two.
    raw["StockCode"] = raw["StockCode"].astype(str).str.strip().str.upper()
    total_rows = len(raw)

    counts = collections.OrderedDict()
    counts["rows_read"] = total_rows

    kept = raw
    for label, predicate in [
        ("dropped_no_customer", lambda d: d["Customer ID"].isna()),
        ("dropped_cancellation",
         lambda d: d["Invoice"].astype(str).str.upper().str.startswith("C")),
        ("dropped_quantity_not_positive", lambda d: d["Quantity"] <= 0),
        ("dropped_price_not_positive", lambda d: d["Price"] <= 0),
    ]:
        # Recompute the mask against the current frame: a mask built on an earlier
        # index would be reindexed and drop the wrong rows.
        mask = predicate(kept)
        counts[label] = int(mask.sum())
        kept = kept.loc[~mask]
    counts["rows_kept"] = len(kept)

    kept = kept.sort_values(["Customer ID", "InvoiceDate", "Invoice"], kind="mergesort")

    # One external utility per item. Price varies between transactions of the same
    # StockCode, so the spread that this collapses is measured below, not assumed away.
    price_by_item = kept.groupby("StockCode")["Price"]
    external = price_by_item.median()
    price_spread = (price_by_item.max() - price_by_item.min()) / price_by_item.median()
    price_spread = price_spread[price_spread.notna()]

    codes = {str(code): index + 1 for index, code in enumerate(sorted(external.index))}

    sequences = []
    for _, group in kept.groupby("Customer ID", sort=True):
        tokens = [(codes[str(row.StockCode)], float(row.Quantity))
                  for row in group.itertuples()]
        if len(tokens) >= args.min_length:
            sequences.append(tokens)

    seq_path = out / f"{args.name}_seq.txt"
    with seq_path.open("w") as handle:
        for tokens in sequences:
            handle.write(" ".join(f"{item}:{quantity:g}" for item, quantity in tokens))
            handle.write("\n")

    util_path = out / f"{args.name}_eui.txt"
    with util_path.open("w") as handle:
        handle.write("# item unit_profit\n")
        for code, index in sorted(codes.items(), key=lambda pair: pair[1]):
            handle.write(f"{index} {float(external[code]):g}\n")

    quantities = [quantity for tokens in sequences for _, quantity in tokens]
    quantities.sort()
    by_item = collections.defaultdict(list)
    for tokens in sequences:
        for item, quantity in tokens:
            by_item[item].append(quantity)
    repeated = {item: values for item, values in by_item.items() if len(values) >= 2}
    varying = {item: values for item, values in repeated.items() if len(set(values)) >= 2}

    mean = statistics.fmean(quantities)
    median = statistics.median(quantities)
    report = {
        "name": args.name,
        # The file name, not the absolute path: the path carried the home directory of the machine
        # that built the database, and the checksum below already identifies the file.
        "source": pathlib.Path(args.source).name,
        "source_sha256": sha256_of(args.source),
        "quantity_protocol": "measured (UCI Quantity column, unmodified)",
        "external_utility_protocol": "measured (UCI Price column, median per StockCode)",
        "role_assignment": {
            "sequence": "Customer ID",
            "order": "InvoiceDate, Invoice, row order",
            "item": "StockCode",
            "internal_utility": "Quantity",
            "external_utility": "Price (median per item)",
        },
        "row_counts": counts,
        "sequences": len(sequences),
        "positions": len(quantities),
        "alphabet": len(codes),
        "quantity_min": quantities[0],
        "quantity_max": quantities[-1],
        "quantity_median": median,
        "quantity_mean": mean,
        "quantity_cv_global": statistics.pstdev(quantities) / mean,
        "quantity_max_over_median": quantities[-1] / median,
        "items_with_ge2_occurrences": len(repeated),
        "items_with_varying_quantity": len(varying),
        "fraction_items_varying": len(varying) / len(repeated) if repeated else None,
        # What collapsing Price to one value per item hides.
        "price_spread_median": float(price_spread.median()),
        "price_spread_p90": float(price_spread.quantile(0.90)),
        "price_spread_max": float(price_spread.max()),
        "seq_sha256": sha256_of(seq_path),
        "eui_sha256": sha256_of(util_path),
    }
    (out / f"{args.name}.report.json").write_text(json.dumps(report, indent=2))

    for key, value in report.items():
        if isinstance(value, dict):
            print(f"{key}:")
            for inner, item in value.items():
                print(f"    {inner:34} {item}")
        else:
            print(f"{key:38} {value}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
