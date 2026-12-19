# SPDX-License-Identifier: MIT
"""Compare the first-order prediction SD(AU'/AU) = s / sqrt(n_eff) with the Monte Carlo spread.

    python3 tools/check_neff_prediction.py --contributions <tree> --grid <tree> [<tree> ...] --out <csv>
    python3 tools/check_neff_prediction.py --self-test

<tree> after --contributions holds au-contributions_* runs (RunQuantityUncertainty
--contributions); the --grid trees hold quantity-uncertainty_* runs. For every (database, rel_sd,
family) cell and every fixed pattern:

    observed  = sample SD over the draws of au_perturbed / au_unperturbed
    predicted = s / sqrt(n_eff), s = the SD of the noise factor: rel_sd * c, with c = 1 for the
                uniform family and c = sqrt(1 - 6 phi(3) / (2 Phi(3) - 1)) = 0.98659 for the normal
                truncated at three standard deviations
    ratio     = observed / predicted

PRE-REGISTERED CRITERION (written before the comparison was first run): with 200 draws the
sample SD has a relative sampling error of about 1 / sqrt(2 * 199) = 5%, so the prediction is
taken to hold when at least 95% of the (cell, pattern) ratios lie in [0.85, 1.15]. The tool prints
that share and exits 0 either way; the share is the result.

Refuses (exit 1) when the fixed pattern of a rank differs between the contribution run and the
grid, or its unperturbed AU differs by more than 1e-9 relative: then the two runs did not mine the
same set and nothing is being compared.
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


def normal_truncated_sd():
    phi3 = math.exp(-4.5) / math.sqrt(2 * math.pi)
    mass = math.erf(3 / math.sqrt(2))
    return math.sqrt(1 - 6 * phi3 / mass)


FACTOR = {"normal": normal_truncated_sd(), "uniform": 1.0}


def read(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def runs(tree, scenario):
    for mp in glob.glob(os.path.join(tree, "**", scenario + "_*", "run_meta.json"), recursive=True):
        yield os.path.dirname(mp)


def compare(contribution_trees, grid_trees, low=0.85, high=1.15):
    contrib = {}
    for t in contribution_trees:
        for d in runs(t, "au-contributions"):
            for r in read(os.path.join(d, "contributions.csv")):
                key = (r["dataset"], int(r["rank"]))
                if key in contrib:
                    sys.exit(f"REFUSED: two contribution rows for {key}")
                contrib[key] = r
    ratios = defaultdict(lambda: defaultdict(list))
    unperturbed = {}
    for t in grid_trees:
        for d in runs(t, "quantity-uncertainty"):
            for r in read(os.path.join(d, "au_draws.csv")):
                key = (r["dataset"], int(r["rank"]))
                if key not in contrib:
                    sys.exit(f"REFUSED: no contribution row for {key}")
                c = contrib[key]
                if c["pattern"] != r["pattern"]:
                    sys.exit(f"REFUSED: rank {key} is {c['pattern']} in the contributions, {r['pattern']} in the grid")
                a0, a1 = float(r["au_unperturbed"]), float(c["au"])
                if abs(a0 - a1) > 1e-9 * max(abs(a0), 1e-300):
                    sys.exit(f"REFUSED: unperturbed AU of {key} is {a1} in the contributions, {a0} in the grid")
                unperturbed[key] = a0
                ratios[(r["dataset"], r["rel_sd"], r["family"])][key[1]].append(
                    float(r["au_perturbed"]) / a0)
    rows, inside, total = [], 0, 0
    for cell in sorted(ratios, key=lambda k: (k[0], float(k[1]), k[2])):
        db, u, fam = cell
        s = float(u) * FACTOR[fam]
        rs = []
        for rank, v in sorted(ratios[cell].items()):
            if len(v) < 2:
                continue
            obs = statistics.stdev(v)
            pred = s / math.sqrt(float(contrib[(db, rank)]["n_eff"]))
            rs.append(obs / pred)
        n_in = sum(low <= x <= high for x in rs)
        inside += n_in
        total += len(rs)
        rows.append({"dataset": db, "rel_sd": u, "family": fam, "patterns": len(rs),
                     "ratio_median": statistics.median(rs), "ratio_min": min(rs), "ratio_max": max(rs),
                     "inside_band": n_in,
                     "n_eff_median": statistics.median(float(contrib[(db, k)]["n_eff"]) for k in ratios[cell]),
                     "largest_share_max": max(float(contrib[(db, k)]["largest_share"]) for k in ratios[cell])})
    return rows, inside, total


def self_test():
    passed, total = 0, 0

    def case(name, ok):
        nonlocal passed, total
        total += 1
        passed += bool(ok)
        print(f"  {'pass' if ok else 'FAIL'}  {name}")

    case("SD of the normal truncated at 3 SD is 0.98659", abs(FACTOR["normal"] - 0.986588) < 1e-5)

    def build(tmp, n_eff, pattern_in_grid="a", au_grid=10.0, spread=0.1):
        c = os.path.join(tmp, "c", "au-contributions_x")
        g = os.path.join(tmp, "g", "quantity-uncertainty_x")
        os.makedirs(c)
        os.makedirs(g)
        for d in (c, g):
            json.dump({"dataset": "T"}, open(os.path.join(d, "run_meta.json"), "w"))
        with open(os.path.join(c, "contributions.csv"), "w") as f:
            f.write("dataset,rank,pattern,au,n_eff,largest_share\nT,1,a,10.0,%s,0.5\n" % n_eff)
        with open(os.path.join(g, "au_draws.csv"), "w") as f:
            f.write("dataset,rel_sd,family,draw,rank,pattern,au_unperturbed,au_perturbed\n")
            for j, z in enumerate((-1, 1, -1, 1)):
                f.write(f"T,0.1,uniform,{j},1,{pattern_in_grid},{au_grid},{au_grid * (1 + spread * z)}\n")
        return os.path.join(tmp, "c"), os.path.join(tmp, "g")

    # observed SD of (0.9, 1.1, 0.9, 1.1) = 0.11547; with n_eff = 1 and s = 0.1 the ratio is 1.1547
    with tempfile.TemporaryDirectory() as tmp:
        rows, inside, n = compare(*map(lambda x: [x], build(tmp, 1.0)))
        case("ratio = observed / (s / sqrt(n_eff)) = 1.1547", abs(rows[0]["ratio_median"] - 1.154700) < 1e-5)
        case("1.1547 counts outside [0.85, 1.15]", inside == 0 and n == 1)
    with tempfile.TemporaryDirectory() as tmp:
        rows, inside, n = compare(*map(lambda x: [x], build(tmp, 4.0, spread=0.05)))
        case("n_eff = 4 halves the prediction: ratio 1.1547 again", abs(rows[0]["ratio_median"] - 1.154700) < 1e-5)
    for name, kw in (("a different pattern at the same rank is refused", {"pattern_in_grid": "b"}),
                     ("a different unperturbed AU is refused", {"au_grid": 10.5})):
        with tempfile.TemporaryDirectory() as tmp:
            try:
                compare(*map(lambda x: [x], build(tmp, 1.0, **kw)))
                case(name, False)
            except SystemExit:
                case(name, True)
    print(f"self-test: {passed}/{total}")
    return 0 if passed == total else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--contributions", nargs="*", default=[])
    ap.add_argument("--grid", nargs="*", default=[])
    ap.add_argument("--out")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.contributions or not a.grid or not a.out:
        ap.error("give --contributions, --grid and --out")
    rows, inside, total = compare(a.contributions, a.grid)
    with open(a.out, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    print(f"{len(rows)} cells, {total} (cell, pattern) ratios; inside [0.85, 1.15]: {inside} "
          f"({inside / total:.4f}); pre-registered threshold 0.95")
    return 0


if __name__ == "__main__":
    sys.exit(main())
