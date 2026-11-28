# SPDX-License-Identifier: MIT
"""Repair the two artifact faults that can be repaired, and refuse the rest.

Two faults in the artifact trees are mechanical and provably lossless to fix:

  duplicate    the same run id stored under several results-push parents, with
               byte-identical contents. The earliest parent is kept, because
               that is when the run actually arrived; later copies are the same
               batch resent. Only byte-identical groups are touched -- a group
               whose copies differ is a real disagreement and is left alone and
               reported, since choosing between them is not a mechanical call.

  unreadable   run_meta.json written on Windows with unescaped backslashes in
               path strings, which no JSON reader parses. The repair escapes
               the backslashes and nothing else, and each file is verified
               before it is written: strip every backslash from the original
               and from the repair, and the two must be identical. A file that
               fails that check is left alone.

Everything else is reported and not touched. A run that records no commit and
no code digest cannot have one invented for it; a scenario name in no registry
cannot be resolved by guessing which experiment it meant.

Nothing is written without --apply. The default run prints what it would do.
"""
import argparse
import collections
import hashlib
import json
import pathlib
import re
import shutil
import sys

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parent
MARKER = ".artifact-tree"
ESCAPE = re.compile(r'(?<!\\)\\(?!["\\/bfnrtu])')


def trees():
    return sorted(marker.parent for marker in REPO.glob(f"*/{MARKER}"))


def digest(run):
    value = hashlib.sha256()
    for path in sorted(run.rglob("*")):
        if path.is_file():
            value.update(path.name.encode())
            value.update(path.read_bytes())
    return value.hexdigest()


def duplicate_groups():
    """Run id -> the directories holding it, for ids held more than once."""
    seen = collections.defaultdict(list)
    for tree in trees():
        for meta in tree.rglob("run_meta.json"):
            seen[meta.parent.name].append(meta.parent)
    return {name: sorted(paths) for name, paths in seen.items() if len(paths) > 1}


def repairable_meta():
    """(path, repaired text) for every metadata file the repair fixes losslessly."""
    out, refused = [], []
    for tree in trees():
        for meta in tree.rglob("run_meta.json"):
            raw = meta.read_text(errors="replace")
            try:
                json.loads(raw)
                continue
            except Exception:
                pass
            repaired = ESCAPE.sub(r"\\\\", raw)
            try:
                json.loads(repaired)
            except Exception as error:
                refused.append((meta, f"still not JSON after escaping: {error}"))
                continue
            # The repair must touch backslashes and nothing else.
            if raw.replace("\\", "") != repaired.replace("\\", ""):
                refused.append((meta, "the repair changed more than backslashes"))
                continue
            out.append((meta, repaired))
    return out, refused


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--apply", action="store_true",
                        help="write the changes; without it nothing is touched")
    arguments = parser.parse_args()

    if not trees():
        print(f"REFUSED: no tree under {REPO} carries a {MARKER} marker.",
              file=sys.stderr)
        return 2

    groups = duplicate_groups()
    removable, disputed = [], []
    for name, paths in groups.items():
        digests = {path: digest(path) for path in paths}
        if len(set(digests.values())) == 1:
            # Keep the earliest parent: that is when the run arrived.
            keep = min(paths, key=lambda p: (p.parent.name, str(p)))
            removable.extend(p for p in paths if p != keep)
        else:
            disputed.append((name, paths))

    repairs, refused = repairable_meta()

    print(f"  duplicate run ids           : {len(groups)}")
    print(f"    byte-identical, removable : {len(removable)} directories")
    print(f"    contents disagree, kept   : {len(disputed)} groups")
    for name, paths in disputed:
        print(f"      {name}: {', '.join(p.parent.name for p in paths)}")
    print(f"  unreadable run_meta.json    : {len(repairs) + len(refused)}")
    print(f"    repairable losslessly     : {len(repairs)}")
    print(f"    refused                   : {len(refused)}")
    for path, why in refused:
        print(f"      {path}: {why}")

    if not arguments.apply:
        print("\n  nothing written -- pass --apply to make these changes")
        for path in removable[:5]:
            print(f"    would remove {path}")
        if len(removable) > 5:
            print(f"    ... and {len(removable) - 5} more directories")
        return 0

    for path in removable:
        shutil.rmtree(path)
    for path, repaired in repairs:
        path.write_text(repaired, encoding="utf-8")
    print(f"\n  removed {len(removable)} duplicate directories, "
          f"repaired {len(repairs)} metadata files")

    still = [m for tree in trees() for m in tree.rglob("run_meta.json")
             if not _parses(m)]
    if still:
        print(f"  FAIL: {len(still)} metadata files still do not parse",
              file=sys.stderr)
        return 1
    print(f"  verified: every run_meta.json under {len(trees())} trees now parses")
    return 0


def _parses(path):
    try:
        json.loads(path.read_text(errors="replace"))
        return True
    except Exception:
        return False


if __name__ == "__main__":
    sys.exit(main())
