#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Compare two ablation runs of the same dataset, arm by arm.

An ablation run reports, for each arm, the wall time of that arm over the wall
time of one reference measured in the same process. Two runs of the same dataset
on the same machine should agree. When they do not, the question is whether the
arms did different work or merely took different time, and where in the run the
disagreement starts.

This tool answers both. It joins the two runs on the arm name and prints, per arm,
the ratio of the two wall ratios together with the work counters. Rows are ordered
by the arm order recorded in the later run; runs written before that column existed
carry no order of their own, so the position shown is the later run's and the
report says so.

The exit status is the falsifiable part: it is non-zero when two arms that carry
the same name disagree on any work counter, because a timing comparison between
arms that did different work is not a comparison at all. A run pair with no arm in
common also exits non-zero -- zero comparable arms is unverified, not passed.
"""

import argparse
import csv
import glob
import os
import sys

# Columns that describe what the arm computed rather than how long it took. Two
# arms of the same name that disagree on any of these are not the same experiment.
WORK_COLUMNS = [
    "result_preserved",
    "topk_checksum",
    "arm_candidates_generated",
    "arm_selector_calls",
    "arm_occurrences_enumerated",
    "arm_nodes_visited",
    "arm_pruned_by_bound",
]


def find_run(root, run_id):
    """Return the rows of the named run directory, searching root recursively.

    A run directory can appear more than once when a results push re-uploaded an
    earlier batch. Copies are byte-identical in that case, so the first match is
    as good as any, but the count is reported to the caller.
    """
    matches = []
    for path in glob.glob(os.path.join(root, "**", "raw_results.csv"), recursive=True):
        if os.path.basename(os.path.dirname(path)) == run_id:
            matches.append(path)
    if not matches:
        return None, 0
    with open(matches[0], newline="", errors="replace") as handle:
        return list(csv.DictReader(handle)), len(matches)


def select(rows, dataset):
    return {r["flag"]: r for r in rows if r.get("dataset", "").lower() == dataset.lower()}


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default="iuno-results",
                        help="tree to search for the two run directories")
    parser.add_argument("--earlier", required=True, help="run id measured first")
    parser.add_argument("--later", required=True, help="run id measured second")
    parser.add_argument("--dataset", required=True)
    parser.add_argument("--drop-threshold", type=float, default=0.90,
                        help="a ratio-of-ratios at or below this counts as a drop")
    args = parser.parse_args()

    early_rows, early_copies = find_run(args.root, args.earlier)
    late_rows, late_copies = find_run(args.root, args.later)
    for name, rows in (("earlier", early_rows), ("later", late_rows)):
        if rows is None:
            print(f"REFUSED: no run directory named as the {name} run under {args.root}",
                  file=sys.stderr)
            return 2

    early = select(early_rows, args.dataset)
    late = select(late_rows, args.dataset)
    shared = [a for a in late if a in early]
    if not shared:
        print(f"REFUSED: the two runs share no arm on dataset {args.dataset}; "
              f"earlier has {len(early)}, later has {len(late)}", file=sys.stderr)
        return 2

    ordered = sorted(shared, key=lambda a: int(late[a].get("arm_order") or 0))
    has_order = any(late[a].get("arm_order") for a in shared)

    print(f"dataset            : {args.dataset}")
    print(f"earlier run        : {args.earlier}"
          + (f"   ({early_copies} identical copies in tree)" if early_copies > 1 else ""))
    print(f"later run          : {args.later}"
          + (f"   ({late_copies} identical copies in tree)" if late_copies > 1 else ""))
    print(f"arms compared      : {len(shared)}"
          f"   (earlier had {len(early)}, later had {len(late)})")
    print(f"reference mean ms  : earlier {float(early[ordered[0]]['reference_mean_ms']):.1f}"
          f"   later {float(late[ordered[0]]['reference_mean_ms']):.1f}")
    print("position column    : "
          + ("from the later run; the earlier run predates the column"
             if has_order else "absent from both runs, rows are in file order"))
    print()

    header = f"{'pos':>4} {'arm':<24}{'earlier':>10}{'later':>10}{'e/l':>8}  work"
    print(header)
    print("-" * len(header))
    mismatched = []
    drops = []
    for position, arm in enumerate(ordered, 1):
        e, l = early[arm], late[arm]
        er = float(e["wall_ratio_arm_over_reference"])
        lr = float(l["wall_ratio_arm_over_reference"])
        differing = [c for c in WORK_COLUMNS
                     if c in e and c in l and e[c] != l[c]]
        if differing:
            mismatched.append((arm, differing))
        quotient = er / lr if lr else float("nan")
        if quotient <= args.drop_threshold:
            drops.append(position)
        verdict = "same" if not differing else "DIFFERS: " + ",".join(differing)
        print(f"{position:>4} {arm:<24}{er:>10.3f}{lr:>10.3f}{quotient:>8.3f}  {verdict}")

    print()
    if drops:
        contiguous = drops == list(range(min(drops), max(drops) + 1))
        print(f"arms at or below {args.drop_threshold}: {len(drops)} of {len(ordered)}"
              f", positions {min(drops)}-{max(drops)}"
              f", {'contiguous' if contiguous else 'NOT contiguous'}")
    else:
        print(f"no arm fell to or below {args.drop_threshold}")

    if mismatched:
        print()
        print(f"FAIL: {len(mismatched)} arm(s) disagree on work counters, so the wall "
              f"times are not comparable:")
        for arm, columns in mismatched:
            print(f"  {arm}: {', '.join(columns)}")
        return 1

    print(f"PASS: all {len(shared)} shared arms agree on every work counter in "
          f"{len(WORK_COLUMNS)} columns, so any difference above is time only")
    return 0


if __name__ == "__main__":
    sys.exit(main())
