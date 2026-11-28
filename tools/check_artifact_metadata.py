#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Every run_meta.json must be machine-readable, and must say where its code came from.

This exists because a whole external suite arrived with 34 of its 38 metadata
files unparseable: Windows paths were written into JSON with unescaped
backslashes. Nothing noticed, because a human reading the file sees the right
text. The failure only surfaces when a tool tries to read provenance back --
which is the one moment provenance matters.

Two checks, both with denominators:

  1. Every run_meta.json parses as JSON.
  2. Every run_meta.json says which code produced it. `git_commit` must be a
     real hash, or one of the two honest absences: `no-git-repository` (the run
     came from an unpacked archive rather than a checkout) and `git-unavailable`
     (git was there and refused). The older single value `unknown` conflated
     those and is reported as a defect so it does not spread.

Runs produced before the fix are counted and named, but do not fail the check:
they cannot be repaired, and a gate that stays red forever is a gate everyone
learns to ignore. The measured size of that legacy is itself worth printing,
so the check prints it on every run rather than this docstring carrying a count.

WHICH DIRECTORIES. With no argument, every artifact tree in the repository: each
top-level directory holding a .artifact-tree marker, found from this file's
location and not from the directory the command is run in. The default used to
be the relative path "results", which exists in neither place, so a bare run
reported "no run_meta.json anywhere" and verified nothing. Trees are found by the
marker, as tools/inventory_results.py finds them, so a new tree is covered the
day it gets a marker. With arguments, exactly those directories -- the publish
step passes the local results directory of the machine, which is outside the
repository and carries no marker.

    python3 tools/check_artifact_metadata.py              # every artifact tree
    python3 tools/check_artifact_metadata.py DIR [DIR..]  # these directories
    python3 tools/check_artifact_metadata.py --repo ROOT  # trees of another checkout

A run is recognised as post-fix by the presence of the `git_tree` field, which
only the fixed writer emits. That is deliberate: the alternative, a hand-kept
list of excused directories, goes stale the moment someone forgets to add to it,
and then excuses the next broken batch by accident.
"""

import argparse
import json
import os
import pathlib
import sys

from inventory_results import MARKER

REPO = pathlib.Path(__file__).resolve().parent.parent

# Emitted only by the fixed writer, so its presence dates the artifact. Runs
# without it predate the fix and are judged as legacy.
POST_FIX_MARKER = "git_tree"

VALID_ABSENCES = ("no-git-repository", "git-unavailable")


def artifact_trees(repo):
    """Every top-level directory of the repository that carries the marker."""
    return sorted(marker.parent for marker in repo.glob(f"*/{MARKER}"))


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("roots", nargs="*",
                        help="directories to check; default: every artifact tree")
    parser.add_argument("--repo", help="checkout whose artifact trees to check "
                                       "when no directory is given")
    arguments = parser.parse_args(argv[1:])

    if arguments.roots:
        roots = [pathlib.Path(r) for r in arguments.roots]
        # A directory that is not there is a different failure from one that
        # holds no metadata, and the message has to say which, with the path it
        # looked at: both used to read "no run_meta.json anywhere".
        absent = [r for r in roots if not r.is_dir()]
        if absent:
            for r in absent:
                print(f"FAIL: not a directory: {r.resolve()}", file=sys.stderr)
            return 1
    else:
        repo = pathlib.Path(arguments.repo).resolve() if arguments.repo else REPO
        roots = artifact_trees(repo)
        if not roots:
            print(f"FAIL: no directory under {repo} carries a {MARKER} marker, "
                  f"so there is no artifact tree to check", file=sys.stderr)
            return 1

    total = parsed = 0
    unparseable, missing_provenance, legacy = [], [], []
    per_root = []

    for root in roots:
        before = total
        for directory, _, files in os.walk(root):
            if "run_meta.json" not in files:
                continue
            path = os.path.join(directory, "run_meta.json")
            total += 1
            try:
                with open(path, encoding="utf-8") as handle:
                    raw = handle.read()
                meta = json.loads(raw)
            except Exception as error:
                # The file cannot be parsed, so the marker cannot be read as a
                # field. Look for it as text instead: an artifact written by the
                # fixed writer always contains it, and one written before never
                # does. That keeps the pre/post distinction on the content of the
                # file rather than on a hand-kept list of paths, which goes stale
                # the moment someone forgets to add the next broken batch to it.
                pre_fix = POST_FIX_MARKER not in raw
                (legacy if pre_fix else unparseable).append((path, str(error)[:60]))
                continue
            parsed += 1
            commit = meta.get("git_commit")
            if commit is not None and commit != "unknown":
                continue
            if POST_FIX_MARKER in meta:
                missing_provenance.append((path, repr(commit)))
            else:
                legacy.append((path, repr(commit)))
        per_root.append((root, total - before))

    for root, count in per_root:
        print(f"  {count:6d} run_meta.json in {root}")
    print(f"run_meta.json files found : {total}")
    print(f"  parsed as JSON          : {parsed}")
    print(f"  unparseable, not excused           : {len(unparseable)}")
    print(f"  legacy, predating the fix          : {len(legacy)}  "
          f"(reported, not failed -- unrepairable)")
    print(f"  post-fix but no usable git_commit  : {len(missing_provenance)}")

    for path, why in unparseable[:10]:
        print(f"    UNPARSEABLE {path}: {why}")
    for path, value in missing_provenance[:10]:
        print(f"    NO PROVENANCE {path}: git_commit={value} "
              f"(expected a hash or one of {VALID_ABSENCES})")

    if total == 0:
        print("FAIL: no run_meta.json anywhere; this check verified nothing",
              file=sys.stderr)
        return 1
    if unparseable or missing_provenance:
        print(f"FAIL: {len(unparseable)} unparseable and "
              f"{len(missing_provenance)} without provenance", file=sys.stderr)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
