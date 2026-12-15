# SPDX-License-Identifier: MIT
"""Summarise RunQuantityUncertainty and its ranking bootstrap.

    python3 tools/summarize_quantity_uncertainty.py <tree> [<tree> ...] --out <dir>
    python3 tools/summarize_quantity_uncertainty.py --self-test

Reads every quantity-uncertainty_* and ranking-bootstrap_* run under the trees (a grid split over
several runs is joined per database) and writes two files into --out:

  propagation.csv  one row per (database, rel_sd, family):
      draws; relative SD of AU over the draws, median and 95th percentile over the fixed patterns;
      share of all pairs of fixed patterns whose order is kept in every draw and on average;
      certified pairs per draw (mean) and flipped certified pairs (total, must be 0);
      scaling violations (total, must be 0); per k, Jaccard and Kendall tau-b of the perturbed
      against the unperturbed top-k: mean, 2.5% and 97.5% percentiles over the draws.
  bootstrap.csv    one row per (database, k): resample 0 (the original database) and the 2.5% and
      97.5% percentiles of the Jaccard index and Kendall tau-b over the other resamples, whether the
      point lies inside them, and how many distinct values the resamples took (1 means the database
      resamples to itself, as a database of one sequence does: no interval is defined).
  greedy_vs_noise.csv  with --greedy: per (database, k), the greedy-versus-exact Jaccard, Kendall
      tau-b and AU error beside the spread of the same statistics under 5% and 10% noise.

Percentiles take the element at rank round-half-up(q (n - 1)) of the sorted values, the convention
of the probes elsewhere in this repository. Counts only, no time columns.

Refuses (exit 1) when a draw records a scaling violation or a flipped certified pair, when a cell
appears in two runs, or when the number of draws differs between the cells of one database.
"""
import argparse
import csv
import glob
import json
import math
import os
import statistics
import sys
import tempfile
from collections import defaultdict


def pct(values, q):
    v = sorted(values)
    return v[int(math.floor(q * (len(v) - 1) + 0.5))]


def runs(trees, scenario):
    out = []
    for t in trees:
        for mp in glob.glob(os.path.join(t, "**", scenario + "_*", "run_meta.json"), recursive=True):
            out.append((json.load(open(mp, encoding="utf-8")), os.path.dirname(mp)))
    return out


def read(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def propagation(trees):
    rows, au, owner = defaultdict(list), defaultdict(list), {}
    for meta, d in runs(trees, "quantity-uncertainty"):
        for r in read(os.path.join(d, "draws.csv")):
            key = (r["dataset"], r["rel_sd"], r["family"])
            if owner.setdefault(key, d) != d:
                sys.exit(f"REFUSED: cell {key} appears in two runs: {owner[key]} and {d}")
            rows[key].append(r)
        for r in read(os.path.join(d, "au_draws.csv")):
            au[(r["dataset"], r["rel_sd"], r["family"])].append(r)
    draws_per_db = defaultdict(set)
    for key, rs in rows.items():
        draws_per_db[key[0]].add(len(rs))
    for db, n in draws_per_db.items():
        if len(n) != 1:
            sys.exit(f"REFUSED: {db} has cells with different numbers of draws: {sorted(n)}")
    out = []
    for key in sorted(rows, key=lambda k: (k[0], float(k[1]), k[2])):
        rs = rows[key]
        viol = sum(int(r["scaling_violations"]) for r in rs)
        flips = sum(int(r["certified_flips"]) for r in rs)
        if viol or flips:
            sys.exit(f"REFUSED: {key} records {viol} scaling violations and {flips} flipped certified pairs")
        ks = sorted(int(c[len("jaccard_k"):]) for c in rs[0] if c.startswith("jaccard_k"))
        ratio = defaultdict(list)
        per_draw = defaultdict(dict)
        for r in au[key]:
            u0, u1 = float(r["au_unperturbed"]), float(r["au_perturbed"])
            ratio[r["pattern"]].append(u1 / u0)
            per_draw[r["draw"]][r["pattern"]] = (u0, u1)
        sds = [statistics.stdev(v) for v in ratio.values() if len(v) > 1]
        kept_all, kept_share = None, None
        if per_draw:
            pats = sorted(next(iter(per_draw.values())))
            pairs = [(a, b) for i, a in enumerate(pats) for b in pats[i + 1:]]
            shares, always = [], set(range(len(pairs)))
            for d in per_draw.values():
                kept = [j for j, (a, b) in enumerate(pairs)
                        if (d[a][0] - d[b][0]) * (d[a][1] - d[b][1]) > 0 or d[a][0] == d[b][0]]
                shares.append(len(kept) / len(pairs) if pairs else 1.0)
                always &= set(kept)
            kept_all = len(always) / len(pairs) if pairs else 1.0
            kept_share = statistics.mean(shares)
        row = {"dataset": key[0], "rel_sd": key[1], "family": key[2], "draws": len(rs),
               "patterns": len(ratio),
               "au_rel_sd_median": pct(sds, 0.5) if sds else "",
               "au_rel_sd_p95": pct(sds, 0.95) if sds else "",
               "pairs_kept_every_draw": kept_all, "pairs_kept_mean_share": kept_share,
               "certified_pairs_mean": statistics.mean(int(r["certified_pairs"]) for r in rs),
               "certified_flips_total": flips, "scaling_violations_total": viol}
        for k in ks:
            for name in ("jaccard", "kendall_tau_b"):
                v = [float(r[f"{name}_k{k}"]) for r in rs]
                row[f"{name}_k{k}_mean"] = statistics.mean(v)
                row[f"{name}_k{k}_p2.5"] = pct(v, 0.025)
                row[f"{name}_k{k}_p97.5"] = pct(v, 0.975)
        out.append(row)
    return out


def bootstrap(trees):
    rows, owner = defaultdict(dict), {}
    for meta, d in runs(trees, "ranking-bootstrap"):
        for r in read(os.path.join(d, "bootstrap.csv")):
            key = (r["dataset"], int(r["resample"]))
            if owner.setdefault(key, d) != d:
                sys.exit(f"REFUSED: resample {key} appears in two runs: {owner[key]} and {d}")
            rows[r["dataset"]][int(r["resample"])] = r
    out = []
    for db in sorted(rows):
        res = rows[db]
        if 0 not in res:
            sys.exit(f"REFUSED: {db} has no resample 0, so no point value to report")
        missing = sorted(set(range(max(res) + 1)) - set(res))
        if missing:
            sys.exit(f"REFUSED: {db} misses resamples {missing[:5]}{'...' if len(missing) > 5 else ''}")
        ks = sorted(int(c[len("jaccard_k"):]) for c in res[0] if c.startswith("jaccard_k"))
        others = [res[b] for b in sorted(res) if b > 0]
        for k in ks:
            # A database of one sequence resamples to itself every time: the interval is then empty
            # of meaning, not narrow. distinct_resamples says how many different values were drawn.
            distinct = len({(r[f"jaccard_k{k}"], r[f"kendall_tau_b_k{k}"]) for r in others})
            row = {"dataset": db, "k": k, "resamples": len(others), "distinct_resamples": distinct}
            for name in ("jaccard", "kendall_tau_b"):
                v = [float(r[f"{name}_k{k}"]) for r in others]
                point = float(res[0][f"{name}_k{k}"])
                lo, hi = (pct(v, 0.025), pct(v, 0.975)) if v else ("", "")
                row[f"{name}_point"] = point
                row[f"{name}_p2.5"] = lo
                row[f"{name}_p97.5"] = hi
                # The percentile interval need not contain the point when the resampling distribution
                # is shifted; the column says so instead of leaving it to the reader.
                row[f"{name}_point_inside"] = (lo <= point <= hi) if v else ""
                row[f"{name}_resample_mean_minus_point"] = statistics.mean(v) - point if v else ""
            out.append(row)
    return out


def comparison(prop, greedy_files):
    """The greedy-versus-exact differences beside the spread the quantity noise induces, per
    (database, k), at 5% and 10% truncated-normal noise."""
    greedy = {}
    for p in greedy_files:
        for r in read(p):
            if r.get("arm") == "HANP+IU-greedy":
                key = (r["dataset"], int(r["k"]))
                if key in greedy:
                    sys.exit(f"REFUSED: two greedy rows for {key}; give one file per database")
                greedy[key] = r
    cells = {(r["dataset"], float(r["rel_sd"]), r["family"]): r for r in prop}
    out = []
    for (db, k), g in sorted(greedy.items()):
        row = {"dataset": db, "k": k, "greedy_jaccard": float(g["jaccard_topk"]),
               "greedy_kendall_tau_b": float(g["kendall_tau_b_over_union"]),
               "greedy_au_rel_error_median": float(g["relative_au_error_median"]),
               "greedy_au_rel_error_p90": float(g["relative_au_error_p90"])}
        present = False
        for u in (0.05, 0.10):
            c = cells.get((db, u, "normal"))
            tag = f"noise{int(round(u * 100)):02d}"
            if c is None or f"jaccard_k{k}_mean" not in c:
                row.update({f"{tag}_au_rel_sd_median": "", f"{tag}_jaccard_p2.5": "",
                            f"{tag}_kendall_tau_b_p2.5": "", f"{tag}_greedy_outside": ""})
                continue
            present = True
            sd = c["au_rel_sd_median"]
            row[f"{tag}_au_rel_sd_median"] = sd
            row[f"{tag}_jaccard_p2.5"] = c[f"jaccard_k{k}_p2.5"]
            row[f"{tag}_kendall_tau_b_p2.5"] = c[f"kendall_tau_b_k{k}_p2.5"]
            # Outside: the greedy ranking agrees with the exact one less than 97.5% of the noisy
            # rankings agree with the unperturbed one, in Jaccard or in Kendall tau-b.
            row[f"{tag}_greedy_outside"] = (row["greedy_jaccard"] < c[f"jaccard_k{k}_p2.5"]
                                            or row["greedy_kendall_tau_b"] < c[f"kendall_tau_b_k{k}_p2.5"])
        if present:
            out.append(row)
    return out


def write(path, rows):
    if not rows:
        return 0
    with open(path, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    return len(rows)


def self_test():
    """Synthetic runs with known answers, then four faults that must each be refused or detected."""
    passed, total = 0, 0

    def make(tmp, cells, viol=0, dup=False):
        for i, (u, fam, draws) in enumerate(cells * (2 if dup else 1)):
            d = os.path.join(tmp, f"quantity-uncertainty_x-{i}_c")
            os.makedirs(d)
            json.dump({"dataset": "T"}, open(os.path.join(d, "run_meta.json"), "w"))
            with open(os.path.join(d, "draws.csv"), "w") as f:
                f.write("dataset,rel_sd,family,draw,certified_pairs,certified_flips,scaling_violations,"
                        "jaccard_k10,kendall_tau_b_k10\n")
                for j in range(draws):
                    f.write(f"T,{u},{fam},{j},3,0,{viol if j == 0 else 0},{0.5 if j % 2 else 1.0},1.0\n")
            with open(os.path.join(d, "au_draws.csv"), "w") as f:
                f.write("dataset,rel_sd,family,draw,rank,pattern,au_unperturbed,au_perturbed\n")
                for j in range(draws):
                    # pattern a: ratio alternates 0.9 / 1.1; pattern b: constant ratio 1; order a > b
                    # flips on odd draws when b's AU sits between 0.9 and 1.1 of a's.
                    f.write(f"T,{u},{fam},{j},1,a,10,{9 if j % 2 else 11}\n")
                    f.write(f"T,{u},{fam},{j},2,b,9.5,9.5\n")

    def case(name, ok):
        nonlocal passed, total
        total += 1
        passed += bool(ok)
        print(f"  {'pass' if ok else 'FAIL'}  {name}")

    with tempfile.TemporaryDirectory() as tmp:
        make(tmp, [("0.1", "normal", 4)])
        r = propagation([tmp])[0]
        case("relative SD of AU: median over {sd(0.9,1.1,0.9,1.1), 0} picks the larger at rank round(0.5)",
             abs(r["au_rel_sd_median"] - statistics.stdev([1.1, 0.9, 1.1, 0.9])) < 1e-12)
        case("pairs kept in every draw is 0 when the one pair flips on odd draws", r["pairs_kept_every_draw"] == 0)
        case("mean share of kept pairs is 0.5", abs(r["pairs_kept_mean_share"] - 0.5) < 1e-12)
        case("Jaccard mean 0.75 and 2.5% percentile 0.5", r["jaccard_k10_mean"] == 0.75 and r["jaccard_k10_p2.5"] == 0.5)
    for name, kw in (("a scaling violation is refused", {"viol": 1}),
                     ("a cell in two runs is refused", {"dup": True})):
        with tempfile.TemporaryDirectory() as tmp:
            make(tmp, [("0.1", "normal", 4)], **kw)
            try:
                propagation([tmp])
                case(name, False)
            except SystemExit:
                case(name, True)
    with tempfile.TemporaryDirectory() as tmp:
        make(tmp, [("0.1", "normal", 4), ("0.2", "normal", 3)])
        try:
            propagation([tmp])
            case("unequal draws between cells are refused", False)
        except SystemExit:
            case("unequal draws between cells are refused", True)
    with tempfile.TemporaryDirectory() as tmp:
        for i, rng in enumerate(((0, 1), (3, 4))):
            d = os.path.join(tmp, f"ranking-bootstrap_x-{i}")
            os.makedirs(d)
            json.dump({"dataset": "T"}, open(os.path.join(d, "run_meta.json"), "w"))
            with open(os.path.join(d, "bootstrap.csv"), "w") as f:
                f.write("dataset,resample,jaccard_k10,kendall_tau_b_k10\n")
                for b in range(rng[0], rng[1] + 1):
                    f.write(f"T,{b},1.0,1.0\n")
        try:
            bootstrap([tmp])
            case("a gap in the bootstrap resamples is refused", False)
        except SystemExit:
            case("a gap in the bootstrap resamples is refused", True)
    prop = [{"dataset": "T", "rel_sd": "0.05", "family": "normal", "au_rel_sd_median": 0.01,
             "jaccard_k10_mean": 1.0, "jaccard_k10_p2.5": 0.9, "kendall_tau_b_k10_p2.5": 0.95}]
    with tempfile.TemporaryDirectory() as tmp:
        g = os.path.join(tmp, "g.csv")
        with open(g, "w") as f:
            f.write("dataset,arm,k,jaccard_topk,kendall_tau_b_over_union,relative_au_error_median,"
                    "relative_au_error_p90\nT,HANP+IU-greedy,10,0.8,0.99,0.05,0.07\n"
                    "T,IUOO-exact (control),10,1,1,0,0\n")
        r = comparison(prop, [g])
        case("greedy Jaccard 0.8 below the noise 2.5% percentile 0.9 is outside",
             len(r) == 1 and r[0]["noise05_greedy_outside"] is True)
        try:
            comparison(prop, [g, g])
            case("a greedy row given twice is refused", False)
        except SystemExit:
            case("a greedy row given twice is refused", True)
    print(f"self-test: {passed}/{total}")
    return 0 if passed == total else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("trees", nargs="*")
    ap.add_argument("--out")
    ap.add_argument("--greedy", nargs="*", default=[],
                    help="raw_results.csv of non-overlap-baselines runs holding the HANP+IU-greedy arm")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.trees or not a.out:
        ap.error("give one or more trees and --out")
    os.makedirs(a.out, exist_ok=True)
    prop = propagation(a.trees)
    n1 = write(os.path.join(a.out, "propagation.csv"), prop)
    n2 = write(os.path.join(a.out, "bootstrap.csv"), bootstrap(a.trees))
    n3 = write(os.path.join(a.out, "greedy_vs_noise.csv"), comparison(prop, a.greedy)) if a.greedy else 0
    print(f"propagation.csv: {n1} cells; bootstrap.csv: {n2} (database, k) rows; "
          f"greedy_vs_noise.csv: {n3} (database, k) rows")
    return 0


if __name__ == "__main__":
    sys.exit(main())
