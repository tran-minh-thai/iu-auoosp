# SPDX-License-Identifier: MIT
"""Detailed tables from the stored quantity-uncertainty draws; no mining, no new draws.

    python3 tools/summarize_uncertainty_detail.py --grid <tree> [<tree> ...] \
        --contributions <tree> --out <directory>
    python3 tools/summarize_uncertainty_detail.py --self-test

Reads draws.csv and au_draws.csv of every quantity-uncertainty_* run under the --grid trees and
contributions.csv of every au-contributions_* run under --contributions, and writes:

certified_pairs.csv  per (database, rel_sd, family): the realised range ratio r_hi / r_lo over
    the draws (mean, min, max), the number of certified pairs among the 50 fixed patterns
    (pairs with AU(P) > (r_hi / r_lo) AU(P') on the unperturbed values; mean, min, max, share of
    the 1225 pairs), and the same count at the theoretical range of the truncation,
    (1 + 3u) / (1 - 3u) for the normal truncated at three standard deviations and
    (1 + sqrt(3) u) / (1 - sqrt(3) u) for the uniform. The certified count is recomputed from
    au_unperturbed, r_lo and r_hi and must equal the stored count in every draw (else exit 1).
au_bias.csv          per cell: mean and SD of AU'/AU - 1 over the 200 draws, summarised over the
    50 patterns, and the number of patterns whose mean differs from 0 by more than three
    standard errors.
neff_by_level.csv    the observed / predicted SD ratio of the n_eff prediction, per rel_sd, with
    the number of (cell, pattern) combinations inside [0.85, 1.15].
neff_outside.csv     every combination outside [0.85, 1.15].
fixed_set_ties.csv   per database: pairs of fixed patterns with equal unperturbed AU (counted as
    kept by the pairs-kept column).
"""
import argparse
import csv
import glob
import math
import os
import statistics
import sys
import tempfile
from collections import defaultdict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check_neff_prediction import FACTOR  # noqa: E402

LOW, HIGH = 0.85, 1.15


def read(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def runs(tree, scenario):
    for mp in sorted(glob.glob(os.path.join(tree, "**", scenario + "_*", "run_meta.json"), recursive=True)):
        yield os.path.dirname(mp)


def theoretical_ratio(u, family):
    h = 3 * u if family == "normal" else math.sqrt(3) * u
    return (1 + h) / (1 - h) if h < 1 else math.inf


def load(grid_trees):
    draws, au = defaultdict(list), defaultdict(lambda: defaultdict(dict))
    for t in grid_trees:
        for d in runs(t, "quantity-uncertainty"):
            for r in read(os.path.join(d, "draws.csv")):
                draws[(r["dataset"], r["rel_sd"], r["family"])].append(r)
            for r in read(os.path.join(d, "au_draws.csv")):
                au[(r["dataset"], r["rel_sd"], r["family"])][r["draw"]][int(r["rank"])] = (
                    r["pattern"], float(r["au_unperturbed"]), float(r["au_perturbed"]))
    return draws, au


def certified(au0, cut):
    return sum(1 for a in au0 for b in au0 if a > cut * b)


def summarize(grid_trees, contribution_trees):
    draws, au = load(grid_trees)
    contrib = {}
    for t in contribution_trees:
        for d in runs(t, "au-contributions"):
            for r in read(os.path.join(d, "contributions.csv")):
                contrib[(r["dataset"], int(r["rank"]))] = r
    cert_rows, bias_rows, outside, ties = [], [], [], {}
    level = defaultdict(list)
    compared = 0
    for key in sorted(draws, key=lambda k: (k[0], float(k[1]), k[2])):
        db, u, fam = key
        per_draw = au[key]
        any_draw = next(iter(per_draw.values()))
        au0 = [any_draw[k][1] for k in sorted(any_draw)]
        n_pairs = len(au0) * (len(au0) - 1) // 2
        ratios, counts = [], []
        for r in draws[key]:
            cut = float(r["r_hi"]) / float(r["r_lo"])
            mine = certified([per_draw[r["draw"]][k][1] for k in sorted(per_draw[r["draw"]])], cut)
            if mine != int(r["certified_pairs"]):
                sys.exit(f"REFUSED: {key} draw {r['draw']}: recomputed {mine} certified pairs, stored "
                         f"{r['certified_pairs']}")
            compared += 1
            ratios.append(cut)
            counts.append(mine)
        th = theoretical_ratio(float(u), fam)
        th_count = certified(au0, th) if math.isfinite(th) else 0
        cert_rows.append({"dataset": db, "rel_sd": u, "family": fam, "draws": len(counts), "pairs": n_pairs,
                          "range_ratio_mean": statistics.mean(ratios), "range_ratio_min": min(ratios),
                          "range_ratio_max": max(ratios), "certified_mean": statistics.mean(counts),
                          "certified_min": min(counts), "certified_max": max(counts),
                          "certified_share_mean": statistics.mean(counts) / n_pairs,
                          "theoretical_ratio": th, "certified_at_theoretical_ratio": th_count,
                          "certified_share_at_theoretical_ratio": th_count / n_pairs})
        ties[db] = sum(1 for i in range(len(au0)) for j in range(i + 1, len(au0)) if au0[i] == au0[j])
        # bias and spread of AU'/AU - 1 per pattern
        per_pattern = defaultdict(list)
        for d in per_draw.values():
            for rank, (_, a0, a1) in d.items():
                per_pattern[rank].append(a1 / a0 - 1)
        means = {k: statistics.mean(v) for k, v in per_pattern.items()}
        sds = {k: statistics.stdev(v) for k, v in per_pattern.items()}
        z = {k: means[k] / (sds[k] / math.sqrt(len(per_pattern[k]))) if sds[k] > 0 else 0.0
             for k in per_pattern}
        pooled = [x for v in per_pattern.values() for x in v]
        bias_rows.append({"dataset": db, "rel_sd": u, "family": fam, "patterns": len(per_pattern),
                          "draws": len(per_draw), "mean_pooled": statistics.mean(pooled),
                          "mean_median": statistics.median(means.values()),
                          "mean_min": min(means.values()), "mean_max": max(means.values()),
                          "sd_median": statistics.median(sds.values()),
                          "patterns_mean_above_3se": sum(x > 3 for x in z.values()),
                          "patterns_mean_below_minus_3se": sum(x < -3 for x in z.values())})
        if contrib:
            s = float(u) * FACTOR[fam]
            for rank, v in per_pattern.items():
                c = contrib[(db, rank)]
                obs = statistics.stdev(v)
                pred = s / math.sqrt(float(c["n_eff"]))
                q = obs / pred
                level[u].append(q)
                if not LOW <= q <= HIGH:
                    outside.append({"dataset": db, "rel_sd": u, "family": fam, "rank": rank,
                                    "pattern": c["pattern"], "n_eff": float(c["n_eff"]),
                                    "observed_sd": obs, "predicted_sd": pred, "ratio": q})
    level_rows = [{"rel_sd": u, "combinations": len(v), "inside": sum(LOW <= x <= HIGH for x in v),
                   "share_inside": sum(LOW <= x <= HIGH for x in v) / len(v),
                   "ratio_median": statistics.median(v), "ratio_min": min(v), "ratio_max": max(v)}
                  for u, v in sorted(level.items(), key=lambda t: float(t[0]))]
    tie_rows = [{"dataset": k, "tied_pairs": v} for k, v in sorted(ties.items())]
    return cert_rows, bias_rows, level_rows, outside, tie_rows, compared


def write(path, rows):
    with open(path, "w", encoding="utf-8", newline="") as f:
        if not rows:
            f.write("")
            return
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)


def self_test():
    passed, total = 0, 0

    def case(name, ok):
        nonlocal passed, total
        total += 1
        passed += bool(ok)
        print(f"  {'pass' if ok else 'FAIL'}  {name}")

    case("certified counts ordered pairs above the cut", certified([10, 4, 2], 2.0) == 2)
    case("a tie is never certified", certified([5, 5], 1.0) == 0)
    case("theoretical ratio of the normal at 10% is 1.3 / 0.7", abs(theoretical_ratio(0.1, "normal") - 1.3 / 0.7) < 1e-12)

    def build(tmp, stored):
        d = os.path.join(tmp, "quantity-uncertainty_x")
        os.makedirs(d)
        open(os.path.join(d, "run_meta.json"), "w").write("{}")
        with open(os.path.join(d, "draws.csv"), "w") as f:
            f.write("dataset,rel_sd,family,draw,r_lo,r_hi,certified_pairs\n")
            f.write(f"T,0.1,uniform,0,0.9,1.1,{stored}\nT,0.1,uniform,1,0.9,1.1,{stored}\n")
        with open(os.path.join(d, "au_draws.csv"), "w") as f:
            f.write("dataset,rel_sd,family,draw,rank,pattern,au_unperturbed,au_perturbed\n")
            for dr, (x, y) in enumerate(((10.5, 3.0), (9.5, 3.2))):
                f.write(f"T,0.1,uniform,{dr},1,a,10.0,{x}\nT,0.1,uniform,{dr},2,b,3.0,{y}\n")
        return tmp

    with tempfile.TemporaryDirectory() as tmp:
        c, b, *_ = summarize([build(tmp, 1)], [])
        case("stored count equal to the recomputed one is accepted", c[0]["certified_mean"] == 1)
        case("mean of AU'/AU - 1 of pattern a is 0", abs(b[0]["mean_max"] - 0.0333333) < 1e-6
             and abs(b[0]["mean_min"] - 0.0) < 1e-12)
    with tempfile.TemporaryDirectory() as tmp:
        try:
            summarize([build(tmp, 2)], [])
            case("a stored count that differs from the recomputed one is refused", False)
        except SystemExit:
            case("a stored count that differs from the recomputed one is refused", True)
    print(f"self-test: {passed}/{total}")
    return 0 if passed == total else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--grid", nargs="*", default=[])
    ap.add_argument("--contributions", nargs="*", default=[])
    ap.add_argument("--out")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.grid or not a.out:
        ap.error("give --grid and --out")
    os.makedirs(a.out, exist_ok=True)
    cert, bias, level, outside, ties, compared = summarize(a.grid, a.contributions)
    for name, rows in (("certified_pairs", cert), ("au_bias", bias), ("neff_by_level", level),
                       ("neff_outside", outside), ("fixed_set_ties", ties)):
        write(os.path.join(a.out, name + ".csv"), rows)
    print(f"{len(cert)} cells; certified counts recomputed and equal to the stored ones in {compared} draws; "
          f"{len(outside)} n_eff combinations outside [{LOW}, {HIGH}]")
    return 0


if __name__ == "__main__":
    sys.exit(main())
