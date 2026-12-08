#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Rebuild Retail-Q from the UCI Online Retail II workbook with the order of rows
inside one invoice permuted.

All rows of one invoice share one timestamp, so after sorting by (customer,
timestamp, invoice) the order of items inside an invoice is the order of rows in
the source file. This script keeps every other step of build_online_retail_qty.py
(same filters, same sort, same item codes, same median price) and only shuffles
the rows within each (customer, timestamp, invoice) group, using a fixed seed.

Seed -1 means "no permutation": the output must equal the repository's
ONLINE_RETAIL_II_QTY.seq/.util byte for byte, which is the check that this
reader reproduces the original builder (standard library only, no pandas).
"""
import argparse
import random
import statistics
import sys
import zipfile
import xml.etree.ElementTree as ET

NS = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"


def read_sheet(zf, name, shared):
    rows = []
    for _, el in ET.iterparse(zf.open(name)):
        if el.tag != NS + "row":
            continue
        cells = {}
        for c in el:
            col = "".join(ch for ch in c.get("r") if ch.isalpha())
            v = c.find(NS + "v")
            if v is None:
                continue
            cells[col] = shared[int(v.text)] if c.get("t") == "s" else v.text
        rows.append(cells)
        el.clear()
    return rows[1:]  # header


def load(path):
    zf = zipfile.ZipFile(path)
    shared = []
    for _, el in ET.iterparse(zf.open("xl/sharedStrings.xml")):
        if el.tag == NS + "si":
            shared.append("".join(t.text or "" for t in el.iter(NS + "t")))
            el.clear()
    out = []
    for sheet in ("xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"):
        out.extend(read_sheet(zf, sheet, shared))
    return out


def build(rows, seed, min_length=2):
    kept = []
    for r in rows:
        if "G" not in r:
            continue                                   # no customer
        inv = r.get("A", "")
        if inv.upper().startswith("C"):
            continue                                   # cancellation
        if float(r["D"]) <= 0 or float(r["F"]) <= 0:
            continue                                   # quantity or price not positive
        code = r["B"].strip().upper()
        # Source numbers such as 85048 arrive as text of an integer; keep the text.
        kept.append((float(r["G"]), float(r["E"]), int(float(inv)), code,
                     float(r["D"]), float(r["F"])))
    # Stable sort on the same key as the builder (customer, timestamp, invoice).
    kept.sort(key=lambda t: (t[0], t[1], t[2]))
    if seed >= 0:
        rng = random.Random(seed)
        i = 0
        while i < len(kept):
            j = i
            while j < len(kept) and kept[j][:3] == kept[i][:3]:
                j += 1
            block = kept[i:j]
            rng.shuffle(block)
            kept[i:j] = block
            i = j
    prices = {}
    for t in kept:
        prices.setdefault(t[3], []).append(t[5])
    codes = {c: n + 1 for n, c in enumerate(sorted(prices))}
    seqs, cur, last = [], [], None
    for t in kept:
        if t[0] != last and cur:
            seqs.append(cur); cur = []
        last = t[0]
        cur.append((codes[t[3]], t[4]))
    if cur:
        seqs.append(cur)
    seqs = [s for s in seqs if len(s) >= min_length]
    seq_text = "".join(" ".join(f"{i}:{q:g}" for i, q in s) + "\n" for s in seqs)
    util_text = "# item unit_profit\n" + "".join(
        f"{n} {statistics.median(prices[c]):g}\n" for c, n in sorted(codes.items(), key=lambda p: p[1]))
    return seq_text, util_text


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--source", required=True)
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--seeds", default="-1", help="comma separated; -1 = no permutation")
    a = ap.parse_args()
    import pathlib
    out = pathlib.Path(a.out_dir); out.mkdir(parents=True, exist_ok=True)
    rows = load(a.source)
    print("rows read", len(rows))
    for s in [int(x) for x in a.seeds.split(",")]:
        seq, util = build(rows, s)
        tag = "identity" if s < 0 else f"perm{s:02d}"
        (out / f"RQ_{tag}.seq").write_text(seq)
        (out / f"RQ_{tag}.util").write_text(util)
        print(tag, len(seq.splitlines()), "sequences")
    return 0


if __name__ == "__main__":
    sys.exit(main())
