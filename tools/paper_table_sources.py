# SPDX-License-Identifier: MIT
"""For each main table of the study: the command that makes its runs, and the provenance of the
runs already stored (commit, data hash, working-tree state), read from RESULTS_INDEX.tsv.

    python3 tools/paper_table_sources.py            # print the report, exit 1 on a problem
    python3 tools/paper_table_sources.py --out docs/TABLE_SOURCES.md

A table maps to one or more scenarios of run.sh. The report counts the stored runs of each
scenario in the tree that carries the table's numbers, resolves every recorded commit to a commit
of the current history through COMMIT_MAP.tsv (the history was rewritten before publication), and
lists the data hashes. A problem is reported, and the exit code is 1, when a scenario is not
registered in run.sh, a table has no stored run, a recorded commit does not resolve, or a
timed table has runs that record no commit.
"""

from __future__ import annotations

import argparse
import csv
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

# (table, what it reports, scenarios, tree that carries the numbers, command shape)
TABLES = [
    ("Databases", "size, alphabet, quantity spread, roughness", ["dataset-profile"], "results-invariant",
     "bash run.sh dataset-profile <database>"),
    ("Position conflicts and value loss of greedy selection", "two-class regime, mined sets",
     ["regime-probe"], "results-invariant", "bash run.sh regime-probe <database>"),
    ("Exact selector against exhaustive search", "correctness on synthetic data", ["correctness"],
     "results-invariant", "bash run.sh correctness"),
    ("Patterns missed by two selectors from prior work", "patterns lost at a utility threshold",
     ["threshold-miss"], "results-invariant", "bash run.sh threshold-miss <database> [--selector ...]"),
    ("Exact selector and traversal: time and memory at the reference point",
     "queue-traversal baseline", ["traversal-baseline"], "iuno-results",
     "bash run.sh traversal-baseline <database>"),
    ("Time ratio when one optimisation is disabled", "ablation", ["ablation"], "iuno-results",
     "bash run.sh ablation <database>"),
    ("Coverage and errors of the rank-invariance criterion", "invariance certificate",
     ["ranking-invariance"], "iuno-results", "bash run.sh ranking-invariance <database>"),
    ("Where the time goes", "phase breakdown", ["phase-breakdown"], "iuno-results",
     "bash run.sh phase-breakdown <database>"),
]


def commit_map() -> dict[str, str]:
    mapping = {}
    for line in (REPO / "COMMIT_MAP.tsv").read_text().splitlines():
        if line.startswith("#") or not line.strip():
            continue
        parts = line.split("\t")
        if len(parts) >= 2:
            mapping[parts[0]] = parts[1]
    return mapping


def resolves(commit: str) -> bool:
    return subprocess.run(["git", "-C", str(REPO), "cat-file", "-e", commit + "^{commit}"],
                          capture_output=True).returncode == 0


def registered(name: str) -> bool:
    for line in (REPO / "run.sh").read_text().splitlines():
        if line.split()[:1] == [name]:
            return True
    return False


def report() -> tuple[list[str], list[str]]:
    rows = list(csv.DictReader(open(REPO / "RESULTS_INDEX.tsv"), delimiter="\t"))
    mapping = commit_map()
    out, problems = [], []
    out.append("| table | scenario | command | tree | runs | commits (current history) | working tree | data hashes |")
    out.append("|---|---|---|---|---:|---|---|---:|")
    for table, what, scenarios, tree, command in TABLES:
        for scenario in scenarios:
            if not registered(scenario):
                problems.append(f"{table}: scenario {scenario} is not registered in run.sh")
            runs = [r for r in rows if r["scenarios"] == scenario and r["tree"] == tree]
            if not runs:
                problems.append(f"{table}: no stored run of {scenario} in {tree}")
                out.append(f"| {table} | `{scenario}` | `{command}` | {tree} | 0 | - | - | - |")
                continue
            commits = Counter(r["git_commit"] for r in runs)
            shown, missing = [], 0
            for commit, n in sorted(commits.items(), key=lambda kv: -kv[1]):
                if commit in ("", "unknown"):
                    missing += n
                    continue
                full = [new for old, new in mapping.items() if old.startswith(commit)]
                if len(set(full)) > 1:
                    problems.append(f"{table}: commit {commit[:10]} matches several map entries")
                current = full[0] if full else commit
                ok = resolves(current)
                if not ok:
                    problems.append(f"{table}: commit {commit[:10]} (mapped to {current[:10]}) is not in the history")
                shown.append(f"{current[:10]}{'' if ok else ' (MISSING)'} x{n}")
            if missing:
                shown.append(f"none recorded x{missing}")
                if tree == "iuno-results":
                    problems.append(f"{table}: {missing} timed run(s) record no commit")
            states = Counter("clean" if r["git_tree"].startswith("clean") else
                             ("modified" if r["git_tree"].startswith("modified") else "not recorded")
                             for r in runs)
            data = {r["dataset_sha256"] for r in runs if r["dataset_sha256"]}
            out.append(f"| {table} | `{scenario}` | `{command}` | {tree} | {len(runs)} | "
                       f"{', '.join(shown)} | {', '.join(f'{k} x{v}' for k, v in sorted(states.items()))} "
                       f"| {len(data)} |")
    return out, problems


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--out", type=Path)
    args = ap.parse_args(argv)
    lines, problems = report()
    text = "\n".join(lines) + "\n"
    if args.out:
        args.out.write_text(text)
    print(text)
    for p in problems:
        print("PROBLEM:", p, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
