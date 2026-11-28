# SPDX-License-Identifier: MIT
"""Refuse a table cell whose verdict is the minority reading across runs.

A cell measured more than once can come back two ways. Choosing the run that
suits the argument, and adding a truthful caveat beside it, still publishes the
minority number -- and the caveat does not travel to the other sections that lean
on that number. This tool counts the runs on each side instead.

It also prints the denominator of every comparison it makes. "No disagreement"
over zero comparable pairs is UNCHECKED, not PASSED, and a summary that collapses
to a tick cannot tell the two apart.

Comparability is the whole difficulty. Two runs of the same cell are only votes
about the same thing when the code, the data, the repetition count and the memory
ceiling all match, and when the reference timing they are scaled against agrees.
A run that fails any of those is dropped from the count -- not counted as a vote,
and not silently ignored either: the summary says how many were dropped and why.

    python3 tools/check_run_tally.py [artifact-root ...]

Exits non-zero when a cell has comparable runs that disagree.
"""

import csv
import glob
import hashlib
import json
import os
import re
import sys
from collections import defaultdict

# Relative to this file, not to wherever it is started from: from the repository
# root the old "../iuno-results" pointed outside it and the check compared nothing.
_REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_ROOTS = [os.path.join(_REPO, "iuno-results"), os.path.join(_REPO, "results-invariant")]
REFERENCE_TOLERANCE = 0.03  # same rule the table generator uses


def repetitions_of(meta):
    hit = re.search(r"--repetitions[_ ](\d+)", meta.get("cmdline", ""))
    return hit.group(1) if hit else "?"


UNREADABLE = []
REPAIRED = []
LEGACY_HASH = []
C1_HASH = []

# Runs written before 2026-08-16 put Windows paths into JSON without escaping the
# backslash, so those files are not valid JSON and every reader drops them. That
# is not cosmetic: one of the three runs of the cell this tool was written for is
# among them, and losing it turns a two-against-one tally into a tie.
#
# The artifacts are NOT edited -- their bytes are the audit trail. The malformation
# is repaired in memory, only for backslashes that do not begin a valid escape, and
# every file that needed it is reported. A reader that silently repaired would be
# the same silent failure one level up.
_LONE_BACKSLASH = re.compile(r'\\(?!["\\/bfnrtu])')


def read_meta(path):
    text = open(path, encoding="utf-8").read()
    try:
        return json.loads(text), False
    except ValueError:
        patched = _LONE_BACKSLASH.sub(r"\\\\", text)
        return json.loads(patched), True


def load(root):
    """Yield (identity, reference_ms, run_id, {cell: verdict}) per ablation run."""
    for path in sorted(glob.glob(os.path.join(root, "**", "ablation_*"), recursive=True)):
        results = os.path.join(path, "raw_results.csv")
        meta_path = os.path.join(path, "run_meta.json")
        if not (os.path.exists(results) and os.path.exists(meta_path)):
            continue
        try:
            meta, repaired = read_meta(meta_path)
            if repaired:
                REPAIRED.append(os.path.basename(path))
        except (ValueError, OSError) as problem:
            # Reported, never skipped in silence. A run whose metadata cannot be
            # parsed is a run that drops out of every tally, and a tally quietly
            # short by one run is exactly the failure this tool exists to catch.
            UNREADABLE.append((os.path.basename(path), type(problem).__name__, str(problem)[:70]))
            continue
        rows = list(csv.DictReader(open(results, encoding="utf-8-sig")))
        if not rows:
            continue
        dataset = rows[0].get("dataset", "?")
        # Rule: every parameter that decides the number belongs to the identity of
        # the cell. The memory ceiling is on this list because a probe run under a
        # smaller heap once entered a table of full-heap runs and nothing objected.
        # A dataset hash written before the scheme changed folds the file PATH into
        # the digest, so the same data under two paths hashes differently and the
        # two runs can never be compared here. That exclusion is structural, not a
        # property of the data, so it is counted and reported: otherwise a clean
        # tally would be read as "everything agreed" when the comparison could not
        # have happened at all.
        # The "c1:" scheme dropped the path but still depended on the operating
        # system (CRLF on the Windows machine, Git Bash's " *-" marker), so a c1
        # run from Windows and one from macOS on identical data fall into two
        # groups. "c2:" (tools/dataset_digest.sh) is the same on both. Both
        # older kinds are counted rather than dropped in silence.
        digest_of_data = str(meta.get("dataset_sha256", "?"))
        if digest_of_data.startswith("c1:"):
            C1_HASH.append(os.path.basename(path))
        elif not digest_of_data.startswith("c2:"):
            LEGACY_HASH.append(os.path.basename(path))
        identity = (
            dataset,
            meta.get("code_sha256", "?"),
            meta.get("dataset_sha256", "?"),
            repetitions_of(meta),
            str(meta.get("max_heap_bytes", "?")),
        )
        try:
            reference = float(rows[0]["reference_mean_ms"])
        except (KeyError, ValueError):
            reference = None
        cells = {}
        for row in rows:
            key = (row.get("flag", "?"), row.get("direction", "?"))
            cells[key] = row.get("separation", "?")
        digest = hashlib.sha256(open(results, "rb").read()).hexdigest()[:16]
        yield identity, reference, os.path.basename(path), cells, digest, path


def inspect(roots):
    found = []
    for root in roots:
        if os.path.isdir(root):
            found.extend(load(root))

    # One execution copied into two trees is ONE measurement, not two votes.
    # Twenty run ids in this project appear in two suite directories at once, and
    # counting each twice would inflate exactly the tally this tool reports.
    # Same id with DIFFERENT content is the opposite problem -- an artifact under
    # a name that describes another run -- and is reported rather than collapsed.
    runs = []
    seen = {}
    duplicates = 0
    mislabelled = []
    for identity, reference, run_id, cells, digest, path in found:
        if run_id in seen:
            if seen[run_id][0] == digest:
                duplicates += 1
            else:
                mislabelled.append((run_id, seen[run_id][1], path))
            continue
        seen[run_id] = (digest, path)
        runs.append((identity, reference, run_id, cells))

    by_identity = defaultdict(list)
    for identity, reference, run_id, cells in runs:
        by_identity[identity].append((reference, run_id, cells))

    compared_pairs = 0
    compared_cells = 0
    dropped_reference = 0
    disagreements = []

    for identity, group in sorted(by_identity.items()):
        if len(group) < 2:
            continue
        # Drop runs whose reference disagrees: they are not scaled against the
        # same baseline, so their ratios are not votes about the same quantity.
        anchor = max(group, key=lambda g: len(g[2]))
        usable = []
        for reference, run_id, cells in group:
            if anchor[0] and reference and \
                    abs(reference - anchor[0]) / min(reference, anchor[0]) > REFERENCE_TOLERANCE:
                dropped_reference += 1
                continue
            usable.append((run_id, cells))
        if len(usable) < 2:
            continue
        seen = defaultdict(list)
        for run_id, cells in usable:
            for cell, verdict in cells.items():
                seen[cell].append((run_id, verdict))
        for cell, votes in sorted(seen.items()):
            if len(votes) < 2:
                continue
            compared_cells += 1
            compared_pairs += len(votes) * (len(votes) - 1) // 2
            tally = defaultdict(list)
            for run_id, verdict in votes:
                tally[verdict].append(run_id)
            if len(tally) > 1:
                ranked = sorted(tally.items(), key=lambda kv: -len(kv[1]))
                disagreements.append((identity[0], cell, ranked))

    return dict(runs=len(runs), identities=len(by_identity), compared_cells=compared_cells,
                compared_pairs=compared_pairs, dropped_reference=dropped_reference,
                disagreements=disagreements, unreadable=list(UNREADABLE),
                repaired=list(REPAIRED), legacy_hash=list(LEGACY_HASH), c1_hash=list(C1_HASH),
                duplicates=duplicates, mislabelled=mislabelled)


def report(roots, quiet=False):
    UNREADABLE.clear()
    REPAIRED.clear()
    LEGACY_HASH.clear()
    C1_HASH.clear()
    r = inspect(roots)
    if not quiet:
        for dataset, cell, ranked in r["disagreements"]:
            flag, direction = cell
            print(f"FAIL: {dataset} {flag}={direction} -- comparable runs disagree")
            for verdict, run_ids in ranked:
                top = len(ranked[0][1])
                tied = sum(1 for _, ids in ranked if len(ids) == top) > 1
                side = "tie" if tied and len(run_ids) == top else (
                    "majority" if len(run_ids) == top else "minority")
                print(f"        {len(run_ids)} run(s) say {verdict:17s} [{side}] {', '.join(run_ids)}")
        print()
        # Denominators, always. A clean line over zero comparisons means the tree
        # holds nothing to compare, which is a different situation from agreement.
        for run_id, first, second in r["mislabelled"]:
            print(f"FAIL: {run_id} names two runs with different content")
            print(f"        {first}")
            print(f"        {second}")
        print(f"  distinct ablation runs      : {r['runs']}")
        print(f"  duplicate copies collapsed  : {r['duplicates']}")
        print(f"  comparable groups           : {r['identities']}")
        print(f"  cells with >= 2 runs        : {r['compared_cells']}")
        print(f"  pairwise comparisons made   : {r['compared_pairs']}")
        print(f"  runs dropped, reference off : {r['dropped_reference']}")
        print(f"  runs on a path-folded hash  : {len(r['legacy_hash'])}  "
              f"(cannot be compared across paths; exclusion is structural)")
        print(f"  runs on an OS-dependent hash: {len(r['c1_hash'])}  "
              f"(c1: comparable only with runs from the same operating system)")
        print(f"  metadata repaired in memory : {len(r['repaired'])}  (unescaped Windows paths; artifacts untouched)")
        print(f"  runs with unreadable metadata: {len(r['unreadable'])}")
        for run_id, kind, detail in r["unreadable"][:3]:
            print(f"        {run_id}: {kind}: {detail}")
        if len(r["unreadable"]) > 3:
            print(f"        ... and {len(r['unreadable']) - 3} more")
        print(f"  cells in disagreement       : {len(r['disagreements'])}")
        if r["compared_pairs"] == 0:
            print("\n  NOTE: nothing was comparable, so this run checked nothing.")
    return r


def self_test(roots):
    """Plant a disagreeing pair and confirm the tool objects.

    The injection is verified to have landed before its result is read: a fault
    that never reached the data would look exactly like a checker that missed it.
    """
    import shutil
    import tempfile
    base = tempfile.mkdtemp(prefix="kiem_mau_so_")
    try:
        source = None
        for root in roots:
            hits = sorted(glob.glob(os.path.join(root, "**", "ablation_*"), recursive=True))
            for h in hits:
                if os.path.exists(os.path.join(h, "raw_results.csv")):
                    source = h
                    break
            if source:
                break
        if source is None:
            print("  no ablation run available to copy; self-test cannot run")
            return False

        first = os.path.join(base, "ablation_selftest_a")
        second = os.path.join(base, "ablation_selftest_b")
        shutil.copytree(source, first)
        shutil.copytree(source, second)

        path = os.path.join(second, "raw_results.csv")
        rows = list(csv.DictReader(open(path, encoding="utf-8-sig")))
        if not rows:
            print("  copied run has no rows; self-test cannot run")
            return False
        before = rows[0]["separation"]
        flipped = "NOT_SEPARATED" if before != "NOT_SEPARATED" else "SEPARATED"
        rows[0]["separation"] = flipped
        with open(path, "w", encoding="utf-8", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
            writer.writeheader()
            writer.writerows(rows)

        check = list(csv.DictReader(open(path, encoding="utf-8-sig")))
        if check[0]["separation"] != flipped:
            print("  INJECTION FAILED TO LAND -- the result below would be meaningless")
            return False
        print(f"  injection landed: {rows[0]['flag']} verdict {before} -> {flipped}")

        r = report([base], quiet=True)
        if r["disagreements"]:
            print(f"  caught: {len(r['disagreements'])} cell(s) flagged over "
                  f"{r['compared_pairs']} comparison(s)")
            return True
        print(f"  MISSED: no objection, over {r['compared_pairs']} comparison(s)")
        return False
    finally:
        shutil.rmtree(base, ignore_errors=True)


def main(argv):
    roots = [a for a in argv[1:] if not a.startswith("--")] or DEFAULT_ROOTS
    if "--self-test" in argv:
        print("self-test: can this checker reject?")
        if not self_test(roots):
            print("\nthe checker is not refutable yet; fix it before trusting a clean run")
            return 2
        print()
    r = report(roots)
    # Unreadable metadata is a failure too: those runs were dropped from every
    # tally above, so a clean disagreement count does not cover them.
    return 1 if (r["disagreements"] or r["unreadable"] or r["mislabelled"]) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
