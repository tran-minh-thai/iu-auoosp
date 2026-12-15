#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""95% intervals for the greedy-versus-exact selection table, from the per-instance export.

An instance is one (pattern, sequence) pair with at least two occurrences, as written by
RunProbes --export-instances true (instances.csv). The table reports, per database:
  - the undercount rate: share of instances where greedy selects fewer occurrences than exact;
  - the value loss of greedy: (exact - greedy) / exact utility, median and 90th percentile.

Resampling unit: the sequence (cluster bootstrap), because the instances of one sequence share
its positions and are not independent. A database with a single sequence has no sequence-level
replication, so its instances (one per pattern) are resampled instead; the output says which.
Percentile intervals, 1000 resamples, fixed seed.

When no instance is undercounted the bootstrap interval of the rate is [0, 0], which says
nothing about how small the rate is; the output then also gives the exact (Clopper-Pearson)
one-sided 97.5% upper bound 1 - 0.025^(1/n) over the n instances, under independence.

    python3 tools/bootstrap_twotier.py <out.csv> <instances.csv> [<instances.csv> ...]
    python3 tools/bootstrap_twotier.py --self-test
"""
import csv
import json
import math
import os
import random
import sys
from collections import defaultdict

RESAMPLES = 1000
SEED = 20261215


def percentile(xs, q):
    """The element at rank round(q * (n - 1)), rounding half up: the definition RegimeProbes uses
    for the table's median and 90th percentile, so the point estimates here equal the table's."""
    if not xs:
        return float("nan")
    s = sorted(xs)
    return s[min(len(s) - 1, math.floor(q * (len(s) - 1) + 0.5))]


def stats(rows):
    n = len(rows)
    under = sum(1 for r in rows if r[0] < r[1])
    loss = [(r[3] - r[2]) / r[3] for r in rows if r[3] > 0]
    return (under / n if n else float("nan"), percentile(loss, 0.5), percentile(loss, 0.9), n, under)


def read(path):
    with open(path, newline="", encoding="utf-8") as fh:
        rows = list(csv.DictReader(fh))
    meta = json.load(open(os.path.join(os.path.dirname(path), "run_meta.json"), encoding="utf-8"))
    out = defaultdict(list)
    for r in rows:
        out[r["sequence_id"]].append((int(r["greedy_selected"]), int(r["exact_selected"]),
                                      float(r["greedy_utility"]), float(r["exact_utility"])))
    return meta["dataset"], out


def interval(clusters, seed=SEED, resamples=RESAMPLES):
    keys = sorted(clusters)
    if len(keys) > 1:
        unit, units = "sequence", [clusters[k] for k in keys]
    else:
        unit, units = "instance", [[x] for x in clusters[keys[0]]] if keys else []
    rng = random.Random(seed)
    point = stats([x for u in units for x in u])
    boots = []
    for _ in range(resamples):
        pick = [units[rng.randrange(len(units))] for _ in range(len(units))]
        boots.append(stats([x for u in pick for x in u]))
    out = {"resampling_unit": unit, "units": len(units), "instances": point[3], "undercounted": point[4]}
    for i, name in enumerate(("undercount_rate", "loss_median", "loss_p90")):
        vals = [b[i] for b in boots if b[i] == b[i]]
        out[name] = point[i]
        out[name + "_lo"] = percentile(vals, 0.025)
        out[name + "_hi"] = percentile(vals, 0.975)
    n = point[3]
    out["undercount_rate_cp_upper"] = (1 - 0.025 ** (1 / n)) if (n and point[4] == 0) else ""
    return out


def self_test():
    ok = []
    # Known answer: 4 sequences, rate 1/4 exactly in the point estimate.
    c = {"0": [(1, 2, 1.0, 2.0)], "1": [(2, 2, 2.0, 2.0)], "2": [(2, 2, 2.0, 2.0)], "3": [(2, 2, 2.0, 2.0)]}
    r = interval(c)
    ok.append(("point rate 1/4", abs(r["undercount_rate"] - 0.25) < 1e-12))
    ok.append(("interval contains point", r["undercount_rate_lo"] <= 0.25 <= r["undercount_rate_hi"]))
    ok.append(("loss median 0, p90 = 0.5 (rank round(2.7) = 3)", r["loss_median"] == 0 and r["loss_p90"] == 0.5))
    # Degenerate: no undercount -> bootstrap [0,0], exact upper bound positive and from n.
    z = {str(i): [(2, 2, 1.0, 1.0)] for i in range(100)}
    r = interval(z)
    ok.append(("zero rate: bootstrap [0,0]", r["undercount_rate_lo"] == r["undercount_rate_hi"] == 0))
    ok.append(("zero rate: exact bound 1-0.025^(1/100)",
               abs(r["undercount_rate_cp_upper"] - (1 - 0.025 ** 0.01)) < 1e-12))
    # Single sequence -> instance resampling, said in the output.
    r = interval({"0": [(1, 2, 1.0, 2.0), (2, 2, 1.0, 1.0)]})
    ok.append(("single sequence resamples instances", r["resampling_unit"] == "instance" and r["units"] == 2))
    # Cluster unit matters: one sequence holding all undercounts gives a wider interval than spread ones.
    clustered = {"0": [(1, 2, 1.0, 2.0)] * 10, **{str(i): [(2, 2, 1.0, 1.0)] * 10 for i in range(1, 10)}}
    spread = {str(i): [(1, 2, 1.0, 2.0)] + [(2, 2, 1.0, 1.0)] * 9 for i in range(10)}
    a, b = interval(clustered), interval(spread)
    ok.append(("clustered undercounts widen the interval",
               a["undercount_rate_hi"] - a["undercount_rate_lo"] > b["undercount_rate_hi"] - b["undercount_rate_lo"]))
    # Injected fault: swapping greedy and exact columns must change the rate.
    sw = {k: [(e, g, eu, gu) for g, e, gu, eu in v] for k, v in c.items()}
    ok.append(("swapped columns detected", interval(sw)["undercount_rate"] != 0.25))
    for n, v in ok:
        print(f"  {'ok  ' if v else 'FAIL'}  {n}")
    print(f"self-test: {sum(v for _, v in ok)}/{len(ok)}")
    return 0 if all(v for _, v in ok) else 1


def main(argv):
    if argv[1:] == ["--self-test"]:
        return self_test()
    if len(argv) < 3:
        sys.exit(__doc__)
    out_rows = []
    for p in argv[2:]:
        name, clusters = read(p)
        r = interval(clusters)
        # The point estimates must equal the run's own pooled row; otherwise the export and the
        # table describe different instances and the interval would be attached to the wrong number.
        with open(os.path.join(os.path.dirname(p), "raw_results.csv"), newline="", encoding="utf-8") as fh:
            row = next(csv.DictReader(fh))
        for mine, theirs in (("instances", "greedy_undercount_instances"),
                             ("undercount_rate", "greedy_undercount_positive_ratio"),
                             ("loss_median", "delta_exact_vs_greedy_median"),
                             ("loss_p90", "delta_exact_vs_greedy_p90")):
            a, b = float(r[mine]), float(row[theirs])
            if not ((a != a and b != b) or abs(a - b) <= 1e-12 * max(1.0, abs(b))):
                sys.exit(f"REFUSED {p}: {mine} recomputed {a} but the run's row has {theirs} = {b}")
        r = {"dataset": name, "source": os.path.basename(os.path.dirname(p)), **r}
        out_rows.append(r)
        print(f"{name:22s} unit={r['resampling_unit']:8s} n={r['instances']:6d} "
              f"rate={r['undercount_rate']:.4f} [{r['undercount_rate_lo']:.4f}; {r['undercount_rate_hi']:.4f}] "
              f"loss_median={r['loss_median']:.4f} [{r['loss_median_lo']:.4f}; {r['loss_median_hi']:.4f}]")
    with open(argv[1], "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=list(out_rows[0]))
        w.writeheader()
        w.writerows(out_rows)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
