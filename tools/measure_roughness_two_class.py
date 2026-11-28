# SPDX-License-Identifier: MIT
"""Test local roughness as a TWO-CLASS separator, not as a cross-database ranker.

The data catalogue established that the roughness statistic separates smooth
tracks from rough ones but does not rank inside the rough region (Spearman
-0.116 across six generated-quantity sets). A later run tested it as a ranker
across nine databases and it lost to the global coefficient of variation. That
run measured the wrong thing. This one asks the question the catalogue's finding
actually licenses: does roughness split the databases where the mechanism can
act from the ones where it cannot?

The label is already measured and already in the paper: the conflicting-pair
ratio, which is exactly zero on the transactional databases.

DESIGN DECISION, declared because it can be wrong. The catalogue's roughness is
defined on ONE long track: a sliding window of width span over consecutive
positions. The transactional databases hold many short sequences instead. A
window is only meaningful INSIDE one sequence, because that is where two
occurrences of a pattern compete for a position; sliding a window across a
sequence boundary would invent a neighbourhood that no occurrence can span. So
the window is confined to a single sequence, per-sequence scores are pooled, and
the number of contributing windows is reported. Where too few windows exist the
answer is NOT COMPUTABLE, which is a finding rather than a missing value.
"""

import glob
import json
import os
import statistics as st
import sys

SPAN = 8  # span_max: the width over which two occurrences can contend

# Conflicting-pair ratio, measured, as reported in the manuscript's regime table.
# None means the database is absent from that table.
LABEL = {
    "baby": 0.1174, "DNA1_gnomad": 0.0013, "COV_ivtcov": 0.0004,
    "ONLINE_RETAIL_II_QTY": 0.0, "ONLINE_RETAIL_II_ALL": 0.0,
    "SIGN": 0.0, "FIFA": 0.0, "BMS1": 0.0, "RPL7A_geuv": None,
}
SHOW = {
    "COV_ivtcov": "COV", "DNA1_gnomad": "DNA1", "RPL7A_geuv": "RPL7A",
    "ONLINE_RETAIL_II_QTY": "Retail-Q", "ONLINE_RETAIL_II_ALL": "Retail-A",
}


def read_sequences(path):
    """Yield one list of quantities per sequence."""
    out = []
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            row = []
            for token in line.split():
                if ":" not in token:
                    continue
                try:
                    row.append(float(token.rsplit(":", 1)[1]))
                except ValueError:
                    pass
            if row:
                out.append(row)
    return out


def read_items(path):
    """Yield one list of item ids per sequence, for the repeat-rate measure."""
    out = []
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            row = [t.rsplit(":", 1)[0] for t in line.split() if ":" in t]
            if row:
                out.append(row)
    return out


def roughness_windows(values, span=SPAN):
    """Per-window scores for one sequence, matching ExactSelectionPolicy.

    Two faults lived here and both are corrected. The loop ran to
    ``len(values) - span``, dropping the LAST window of every sequence; the Java
    condition is ``start + width <= length``, which is one window more. On a long
    track that is a rounding difference, which is exactly why it survived four
    databases agreeing to four decimals.

    Sequences shorter than the window were skipped outright. The reference
    narrows the window to ``min(span, length)`` instead and only skips sequences
    below two positions. Skipping them turned the reported figure for a database
    of short sequences into a statistic of its longest few percent.
    """
    if len(values) < 2:
        return []
    width = min(span, len(values))
    scores = []
    for i in range(len(values) - width + 1):
        window = values[i:i + width]
        mean = st.mean(window)
        if mean > 0:
            scores.append(st.pstdev(window) / mean)
    return scores


def measure(seq_path):
    sequences = read_sequences(seq_path)
    items = read_items(seq_path)
    scores = []
    contributing = 0
    for row in sequences:
        got = roughness_windows(row)
        if got:
            contributing += 1
            scores.extend(got)
    lengths = [len(r) for r in sequences]
    repeated = sum(1 for r in items if len(set(r)) < len(r))
    return {
        "sequences": len(sequences),
        "mean_length": st.mean(lengths) if lengths else 0.0,
        "sequences_longer_than_span": sum(1 for n in lengths if n > SPAN),
        "sequences_contributing": contributing,
        "windows": len(scores),
        "roughness": st.mean(scores) if scores else None,
        "repeated_item_sequence_rate": repeated / len(items) if items else 0.0,
    }


def find(root, name):
    hits = glob.glob(os.path.join(root, "**", name + ".seq"), recursive=True)
    return hits[0] if hits else None


def main(root):
    rows = {}
    for name in LABEL:
        path = find(root, name)
        if path is None:
            print(f"  MISSING {name}", file=sys.stderr)
            continue
        rows[name] = measure(path)
        rows[name]["source"] = os.path.relpath(path, root)
        rows[name]["conflict_pair_ratio"] = LABEL[name]

    head = (f"{'database':10s} {'seqs':>7s} {'mean len':>9s} {'>span':>7s} "
            f"{'windows':>9s} {'roughness':>10s} {'repeat%':>8s} {'conflict':>9s}")
    print(head)
    print("-" * len(head))
    for name, r in sorted(rows.items(), key=lambda kv: -(kv[1]["roughness"] or -1)):
        rough = f"{r['roughness']:.4f}" if r["roughness"] is not None else "NOT COMP"
        lab = "-" if r["conflict_pair_ratio"] is None else f"{r['conflict_pair_ratio']:.4f}"
        print(f"{SHOW.get(name, name):10s} {r['sequences']:7d} {r['mean_length']:9.1f} "
              f"{r['sequences_longer_than_span']:7d} {r['windows']:9d} {rough:>10s} "
              f"{100 * r['repeated_item_sequence_rate']:7.1f}% {lab:>9s}")

    print()
    acts = [n for n, r in rows.items()
            if r["conflict_pair_ratio"] not in (None, 0.0)]
    inert = [n for n, r in rows.items() if r["conflict_pair_ratio"] == 0.0]
    print(f"labelled: {len(acts)} where the mechanism acts, {len(inert)} where it cannot, "
          f"{sum(1 for r in rows.values() if r['conflict_pair_ratio'] is None)} unlabelled")

    for field in ("roughness", "repeated_item_sequence_rate", "mean_length"):
        a = [rows[n][field] for n in acts if rows[n][field] is not None]
        b = [rows[n][field] for n in inert if rows[n][field] is not None]
        na = sum(1 for n in acts if rows[n][field] is None)
        nb = sum(1 for n in inert if rows[n][field] is None)
        print(f"\n{field}:")
        print(f"  acts  n={len(a)} (not computable {na}) "
              f"range {min(a):.4f}-{max(a):.4f}" if a else f"  acts  n=0 (not computable {na})")
        print(f"  inert n={len(b)} (not computable {nb}) "
              f"range {min(b):.4f}-{max(b):.4f}" if b else f"  inert n=0 (not computable {nb})")
        if a and b:
            gap = min(a) - max(b) if min(a) > max(b) else max(a) - min(b)
            sep = min(a) > max(b) or max(a) < min(b)
            print(f"  SEPARATES: {'yes' if sep else 'NO'}"
                  + (f", threshold anywhere in ({max(b):.4f}, {min(a):.4f})" if sep and min(a) > max(b) else ""))

    print()
    print(json.dumps(rows, indent=1, sort_keys=True, default=str))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")
