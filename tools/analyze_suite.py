#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Read a finished suite and print what it does and does not establish.

Point it at one suite, a results tree the dedicated machine published:

    python3 tools/analyze_suite.py iuno-results/20260902-151926
    python3 tools/analyze_suite.py                  # the latest suite
    python3 tools/analyze_suite.py --repo ROOT      # the latest suite of ROOT

With no path it reads the latest suite of the measurement tree -- the top-level
directory whose .artifact-tree marker says "role: measurement" -- found from
this file's location, not from the directory the command is typed in. The
default used to be the relative path "results", which exists nowhere, so a bare
run always ended in "No run found".

"Latest" means the suite whose FIRST commit is newest: the commit that added
it. Not the name, because an imported suite is not named by timestamp. Not the
most recent commit touching it either, because any later edit to an old suite
would then make it the latest; that is what the listing in pull_and_analyze.sh
did while its comment said otherwise. A suite not yet committed arrived after
every committed one and counts as the latest. The choice is printed, and a
latest suite with no run is reported as such rather than skipped for an older
one: an empty newest suite is usually a suite that failed.

The order is deliberate. Provenance and failures come first, because a number
from a run that exited non-zero, or from code nobody can identify, is not a
number yet. Then the databases, because a measurement on a database where the
mechanism cannot act says nothing about the mechanism. Only then the results.

Every count is printed with its denominator. A check over zero comparable cases
is reported as unverified, never as passed.
"""

import argparse
import csv
import glob
import json
import math
import os
import pathlib
import re
import subprocess
import sys
from collections import defaultdict

from inventory_results import MARKER

REPO = pathlib.Path(__file__).resolve().parent.parent


def load_meta(run_dir):
    path = os.path.join(run_dir, "run_meta.json")
    if not os.path.exists(path):
        return None
    try:
        with open(path) as handle:
            return json.load(handle)
    except Exception:
        # Windows paths with unescaped backslashes; recover the few fields that
        # matter by scanning, rather than discarding the run.
        recovered = {}
        with open(path) as handle:
            for line in handle:
                if ":" not in line:
                    continue
                key, _, value = line.strip().partition(":")
                recovered[key.strip().strip('",')] = value.strip().strip(',').strip('"')
        recovered["_unparseable"] = True
        return recovered


def load_rows(run_dir):
    path = os.path.join(run_dir, "raw_results.csv")
    if not os.path.exists(path):
        return []
    with open(path) as handle:
        return list(csv.DictReader(handle))


# The algorithm was renamed from IUNO to IUOO, and the arm label is a value
# inside the result files, not a name in the code. Artifacts written before the
# rename say IUNO-exact; ones written after say IUOO-exact. They are the same
# arm. Reading them under one name is how the earlier measurements carry over --
# rewriting the files would make them describe a run that did not happen.
ARM_ALIASES = {"IUNO-exact": "IUOO-exact", "IUNO-q1": "IUOO-q1",
               "IUNO-exact (control)": "IUOO-exact (control)"}


def arm_of(row):
    raw = row.get("arm", "")
    return ARM_ALIASES.get(raw, raw)


def number(row, key, default=None):
    try:
        return float(row[key])
    except (KeyError, TypeError, ValueError):
        return default


def section(title):
    print()
    print("=" * 78)
    print(title)
    print("=" * 78)


def report_provenance(runs):
    section("PROVENANCE — read this before quoting any number")
    commits, trees, codes, unparseable = set(), set(), set(), 0
    for _, meta in runs:
        if meta.get("_unparseable"):
            unparseable += 1
        commits.add(meta.get("git_commit", "MISSING"))
        trees.add(meta.get("git_tree", "MISSING"))
        codes.add(meta.get("code_sha256", "MISSING"))
    print(f"runs with metadata            : {len(runs)}")
    print(f"metadata files unparseable    : {unparseable} / {len(runs)}")
    print(f"distinct git_commit           : {sorted(commits)}")
    print(f"distinct git_tree             : {sorted(trees)}")
    print(f"distinct code_sha256          : {sorted(codes)}")
    # A run with no dataset records no dataset hash either; that is not a second
    # build, and reporting it as one would cry wolf on every tree.
    real_codes = {c for c in codes if c != "MISSING"}
    if len(real_codes) > 1:
        print("  WARNING: more than one code version in this tree; the numbers are "
              "not all from the same build.")
    if any(c in ("unknown", "MISSING") for c in commits):
        print("  WARNING: at least one run cannot name the code that produced it.")
    if any("MODIFIED" in str(t) for t in trees):
        print("  WARNING: at least one run came from a dirty working tree, so its "
              "commit describes code that did not run.")


def report_failures(root):
    section("EXIT CODES — a failed run is not a slow run")
    logs = [l for l in sorted(glob.glob(os.path.join(root, "**", "runs.tsv"),
                                        recursive=True))
            if "/dry-run/" not in l.replace(os.sep, "/")
            and "/preflight/" not in l.replace(os.sep, "/")]
    if not logs:
        print("no runs.tsv found; the suite log is missing and failures cannot be ruled out")
        return
    total = bad = 0
    for log in logs:
        with open(log) as handle:
            rows = list(csv.DictReader(handle, delimiter="\t"))
        for row in rows:
            total += 1
            code = row.get("exit_code", "?")
            if code not in ("0", "skipped"):
                bad += 1
                print(f"  FAILED  {row.get('experiment')} / {row.get('database')} "
                      f"exit={code}  ({os.path.basename(os.path.dirname(log))})")
    print(f"runs recorded: {total}   non-zero exit: {bad}")
    if bad == 0:
        print("  all recorded runs exited zero")


def report_databases(runs):
    section("DATABASES — can the mechanism act here at all")
    seen = {}
    for run_dir, meta in runs:
        for row in load_rows(run_dir):
            name = row.get("dataset")
            if not name or name in seen:
                continue
            cv = number(row, "quantity_cv")
            if cv is None:
                continue
            seen[name] = (cv, row.get("alphabet_size"), row.get("sequence_count"))
    if not seen:
        print("no database reported quantity_cv; nothing to judge")
        return
    print(f"{'database':<24}{'quantity_cv':>13}{'|alphabet|':>12}{'sequences':>11}")
    for name, (cv, alphabet, sequences) in sorted(seen.items(), key=lambda kv: -kv[1][0]):
        print(f"{name:<24}{cv:>13.4f}{str(alphabet):>12}{str(sequences):>11}")
    # Generated quantities come off one generator and land within a hair of each
    # other. Four databases agreeing to three decimals is not four confirmations.
    values = sorted(v[0] for v in seen.values())
    tight = [v for v in values if abs(v - values[len(values) // 2]) < 0.05]
    if len(tight) >= 3:
        print(f"  NOTE: {len(tight)} of {len(values)} databases have quantity_cv within "
              f"0.05 of each other. That is the signature of one generator, so they "
              f"are not independent evidence about quantity.")


def report_degeneracy(runs):
    section("SELECTION — does greedy ever lose to the exact optimum here")
    rows_seen = 0
    print(f"{'database':<24}{'pairs':>8}{'greedy undercount':>20}{'worst shortfall':>17}")
    for run_dir, meta in runs:
        if meta.get("scenario") != "degeneracy":
            continue
        for row in load_rows(run_dir):
            rows_seen += 1
            rate = number(row, "greedy_undercount_rate", 0.0)
            print(f"{row.get('dataset',''):<24}"
                  f"{row.get('pattern_sequence_pairs','?'):>8}"
                  f"{100 * rate:>19.2f}%"
                  f"{row.get('worst_shortfall_on_one_pair','?'):>17}")
    if rows_seen == 0:
        print("  no degeneracy run in this tree: UNVERIFIED, not passed")
        return
    print(f"  databases checked: {rows_seen}")


def report_baselines(runs):
    section("ARMS — what each isolated change does to the ranking")
    any_rows = False
    print(f"{'database':<22}{'k':>4}  {'arm':<24}{'jaccard':>9}{'tau':>9}{'auErrMed':>10}")
    for run_dir, meta in runs:
        if meta.get("scenario") != "non-overlap-baselines":
            continue
        for row in load_rows(run_dir):
            any_rows = True
            print(f"{row.get('dataset',''):<22}{row.get('k',''):>4}  "
                  f"{arm_of(row):<24}"
                  f"{number(row,'jaccard_topk',float('nan')):>9.4f}"
                  f"{number(row,'kendall_tau_b_over_union',float('nan')):>9.4f}"
                  f"{number(row,'relative_au_error_median',float('nan')):>10.4f}")
    if not any_rows:
        print("  no non-overlap-baselines run in this tree: UNVERIFIED")


def report_bounds(runs):
    section("BOUNDS — safety first, tightness second")
    by_db = defaultdict(dict)
    for run_dir, meta in runs:
        if meta.get("scenario") != "bound-tightness":
            continue
        for row in load_rows(run_dir):
            by_db[row.get("dataset", "")][row.get("bound", "")] = row
    if not by_db:
        print("  no bound-tightness run in this tree: UNVERIFIED")
        return
    print(f"{'database':<22}{'bound':<28}{'subtree_safe':>13}{'violations':>12}"
          f"{'median over':>13}")
    for database, bounds in by_db.items():
        for name, row in bounds.items():
            print(f"{database:<22}{name:<28}{row.get('subtree_safe','?'):>13}"
                  f"{row.get('self_safety_violations','?'):>12}"
                  f"{number(row,'over_ratio_median',float('nan')):>13.2f}")
    print()
    print("Candidate 2 against Candidate 1, and the 15-20% rule registered in advance:")
    for database, bounds in by_db.items():
        one, two = bounds.get("no-auub-1"), bounds.get("no-auub-2")
        if not one or not two:
            continue
        a, b = number(one, "over_ratio_median"), number(two, "over_ratio_median")
        if not a:
            continue
        gain = 100 * (a - b) / a
        print(f"  {database:<22}{a:>8.2f} -> {b:>8.2f}   {gain:>6.1f}%   "
              f"{'PASS' if gain >= 15 else 'FAIL'}")


def report_ablation(runs):
    section("ABLATION — result invariance, then what actually pays")
    by_db_checksums = defaultdict(set)
    rows_by_db = defaultdict(dict)
    skipped_declared = {}
    for run_dir, meta in runs:
        if meta.get("scenario") != "ablation":
            continue
        skipped_declared[run_dir] = meta.get("arms_skipped")
        for row in load_rows(run_dir):
            database = row.get("dataset", "")
            by_db_checksums[database].add(row.get("topk_checksum"))
            rows_by_db[database][f"{row.get('flag')}={row.get('direction')}"] = row
    if not rows_by_db:
        print("  no ablation run in this tree: UNVERIFIED")
        return
    for database, checksums in by_db_checksums.items():
        verdict = "OK" if len(checksums) == 1 else f"BROKEN: {checksums}"
        print(f"  {database:<24} distinct top-k checksums: {len(checksums)}  {verdict}")
    undeclared = [d for d, v in skipped_declared.items() if v is None]
    if undeclared:
        print(f"  WARNING: {len(undeclared)} of {len(skipped_declared)} ablation runs do "
              f"not record arms_skipped, so a narrowed ablation cannot be told apart "
              f"from a complete one.")
    else:
        for run_dir, value in skipped_declared.items():
            if value:
                print(f"  arms skipped in {os.path.basename(run_dir)}: {value}")
    print()
    databases = list(rows_by_db)
    flags = sorted({f for v in rows_by_db.values() for f in v})
    print(f"{'flag=direction':<32}" + "".join(f"{d[:15]:>17}" for d in databases))
    for flag in flags:
        line = f"{flag:<32}"
        for database in databases:
            row = rows_by_db[database].get(flag)
            if not row:
                line += f"{'-':>17}"
                continue
            ratio = number(row, "wall_ratio_arm_over_reference", float("nan"))
            separated = "S" if row.get("separation") == "SEPARATED" else "below"
            preserved = "" if row.get("result_preserved") == "true" else "/BROKEN"
            line += f"{f'{ratio:.2f}x/{separated}{preserved}':>17}"
        print(line)


def report_scalability(runs):
    section("SCALABILITY — growth, and how the tool labels its own timings")
    points = defaultdict(list)
    classes = set()
    for run_dir, meta in runs:
        if meta.get("scenario") != "scalability":
            continue
        for row in load_rows(run_dir):
            classes.add(row.get("timing_class", "?"))
            if row.get("axis") != "sequence_count":
                continue
            size = number(row, "positions_in_subset")
            wall = number(row, "wall_ms_probe")
            if size and wall:
                points[row.get("dataset", "")].append((size, wall))
    if not points:
        print("  no scalability run in this tree: UNVERIFIED")
        return
    print(f"  timing_class as recorded by the tool: {sorted(classes)}")
    print(f"{'database':<24}{'positions':>22}{'seconds':>20}{'exponent':>11}")
    for database, values in points.items():
        values.sort()
        exponent = (math.log(values[-1][1] / values[0][1])
                    / math.log(values[-1][0] / values[0][0]))
        print(f"{database:<24}{f'{values[0][0]:.0f} -> {values[-1][0]:.0f}':>22}"
              f"{f'{values[0][1]/1000:.2f} -> {values[-1][1]/1000:.2f}':>20}"
              f"{exponent:>11.2f}")


def report_external(runs):
    section("EXTERNAL BASELINE")
    any_rows = False
    for run_dir, meta in runs:
        if meta.get("scenario") != "external-baseline":
            continue
        for row in load_rows(run_dir):
            any_rows = True
            ours = number(row, "ours_mean_ms", float("nan"))
            theirs = number(row, "baseline_mean_ms", float("nan"))
            ours_sd = number(row, "ours_sd_ms", float("nan"))
            print(f"  {row.get('dataset','')}: ours {ours:.2f} +/- {ours_sd:.2f} ms vs "
                  f"{row.get('baseline','?')} {theirs:.2f} ms, "
                  f"verdict {row.get('separation_verdict','?')}, "
                  f"same JVM {row.get('same_jvm','?')}, "
                  f"timing_class {row.get('timing_class','?')}")
            if ours and ours_sd and ours_sd / ours > 0.10:
                print(f"    NOTE: our standard deviation is "
                      f"{100 * ours_sd / ours:.0f}% of the mean; a ratio on this "
                      f"workload does not carry a performance claim.")
    if not any_rows:
        print("  no external-baseline run in this tree: UNVERIFIED")


def measurement_tree(repo):
    """The one top-level directory whose marker declares the measurement role."""
    found = []
    for marker in sorted(repo.glob(f"*/{MARKER}")):
        role = re.search(r"^role:\s*(\S+)", marker.read_text(encoding="utf-8"), re.M)
        if role and role.group(1) == "measurement":
            found.append(marker.parent)
    return found


def suites_by_arrival(tree):
    """Suites of a tree, oldest first by the commit that added each one.

    Returns (suites, error). A suite git has never seen sorts last; ties, which
    happen when one commit adds several suites, fall back to the name.
    """
    suites = sorted(d for d in tree.iterdir() if d.is_dir())
    keyed = []
    for suite in suites:
        result = subprocess.run(
            ["git", "-C", str(tree), "log", "--reverse", "--format=%ct", "--",
             suite.name], capture_output=True, text=True)
        if result.returncode != 0:
            return None, (f"git cannot read the history of {tree} "
                          f"({result.stderr.strip()[:120]}); pass the suite "
                          f"directory explicitly")
        stamps = result.stdout.split()
        keyed.append((int(stamps[0]) if stamps else float("inf"), suite.name, suite))
    keyed.sort(key=lambda k: (k[0], k[1]))
    return [(suite, added) for added, _, suite in keyed], None


def choose_root(arguments):
    """The directory to read, or (None, message) when there is none to read."""
    if arguments.suite:
        root = pathlib.Path(arguments.suite)
        if not root.is_dir():
            return None, f"not a directory: {root.resolve()}"
        return str(root), None
    repo = pathlib.Path(arguments.repo).resolve() if arguments.repo else REPO
    trees = measurement_tree(repo)
    if len(trees) != 1:
        return None, (f"expected exactly one directory under {repo} whose "
                      f"{MARKER} says 'role: measurement', found {len(trees)}"
                      f"{': ' + ', '.join(t.name for t in trees) if trees else ''}"
                      f"; pass the suite directory explicitly")
    suites, error = suites_by_arrival(trees[0])
    if error:
        return None, error
    if not suites:
        return None, f"{trees[0]} holds no suite directory"
    latest, added = suites[-1]
    when = "not yet committed" if added == float("inf") else "added last"
    print(f"Chosen     : latest of {len(suites)} suites in {trees[0].name}/ "
          f"({when}); pass a suite directory to read another")
    return str(latest), None


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("suite", nargs="?",
                        help="suite directory to read; default: the latest suite")
    parser.add_argument("--repo", help="checkout whose latest suite to read when "
                                       "no suite is given")
    arguments = parser.parse_args(argv[1:])
    root, problem = choose_root(arguments)
    if problem:
        print(f"REFUSED: {problem}", file=sys.stderr)
        return 1
    runs, excluded = [], []
    for directory, _, files in os.walk(root):
        if "run_meta.json" not in files:
            continue
        meta = load_meta(directory)
        if not meta:
            continue
        # A tree usually carries dry-run and preflight directories from whoever
        # was setting the machine up, and in the tree this was written for those
        # came from a different machine entirely. Averaging them in would be the
        # exact mistake the suite exists to avoid.
        marker = directory.replace(os.sep, "/")
        if "/dry-run/" in marker or "/preflight/" in marker:
            excluded.append(directory)
            continue
        runs.append((directory, meta))
    if not runs:
        print(f"No run found under {root}. Nothing to analyse.", file=sys.stderr)
        return 1
    print(f"Suite tree : {root}")
    print(f"Runs found : {len(runs)}")
    if excluded:
        print(f"Excluded   : {len(excluded)} dry-run/preflight runs, which are setup "
              f"probes and in at least one tree came from a different machine")
    report_provenance(runs)
    report_failures(root)
    report_databases(runs)
    report_degeneracy(runs)
    report_baselines(runs)
    report_bounds(runs)
    report_ablation(runs)
    report_scalability(runs)
    report_external(runs)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
