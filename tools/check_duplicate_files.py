# SPDX-License-Identifier: MIT
"""Refuse a source file that exists in two directories at once.

Two copies of one file drift, and the drift is silent: the copy that is edited
looks right, the copy that is read looks right, and nothing compares them. The
cheapest moment to remove a duplicate is while the two are still identical --
once they differ, deciding which one is correct costs far more than the copy
ever saved.

Identical copies are reported as well as drifted ones, and identical is NOT a
pass. It only means the failure has not happened yet.

    python3 tools/check_duplicate_files.py [dir-a dir-b]
    python3 tools/check_duplicate_files.py --self-test

Exits non-zero when any file name appears in both directories.
"""

import hashlib
import os
import shutil
import sys
import tempfile

# Relative to this file, not to wherever it is started from: from the repository
# root the old "." and "../../paper/tools" named an empty pair and compared nothing.
_HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_A = _HERE
DEFAULT_B = os.path.normpath(os.path.join(_HERE, "..", "..", "paper", "tools"))


def digest(path):
    return hashlib.sha256(open(path, "rb").read()).hexdigest()[:16]


def listing(directory):
    if not os.path.isdir(directory):
        return {}
    return {name: os.path.join(directory, name)
            for name in os.listdir(directory) if name.endswith(".py")}


def inspect(dir_a, dir_b):
    a, b = listing(dir_a), listing(dir_b)
    shared = sorted(set(a) & set(b))
    findings = []
    for name in shared:
        same = digest(a[name]) == digest(b[name])
        findings.append((name, "identical" if same else "DRIFTED", a[name], b[name]))
    return dict(a=len(a), b=len(b), shared=shared, findings=findings)


def report(dir_a, dir_b, quiet=False):
    r = inspect(dir_a, dir_b)
    if not quiet:
        for name, state, pa, pb in r["findings"]:
            note = ("still byte-identical -- remove one now, while that is still cheap"
                    if state == "identical" else
                    "the two copies DIFFER; decide which is correct before anything else")
            print(f"FAIL: {name} exists in both directories ({state})")
            print(f"        {pa}")
            print(f"        {pb}")
            print(f"        {note}")
        print()
        print(f"  files in {dir_a:<14}: {r['a']}")
        print(f"  files in {dir_b:<14}: {r['b']}")
        print(f"  names in both        : {len(r['shared'])}")
        print(f"    of those, drifted  : {sum(1 for f in r['findings'] if f[1] == 'DRIFTED')}")
        if r["a"] == 0 or r["b"] == 0:
            print("\n  NOTE: one directory is empty or absent, so nothing was compared.")
    return r


def self_test():
    """Plant a duplicate and confirm the tool objects, both identical and drifted."""
    base = tempfile.mkdtemp(prefix="kiem_hai_ban_")
    try:
        one, two = os.path.join(base, "one"), os.path.join(base, "two")
        os.makedirs(one)
        os.makedirs(two)
        open(os.path.join(one, "only_here.py"), "w").write("x = 1\n")
        clean = report(one, two, quiet=True)
        if clean["shared"]:
            print("  MISSED: objected when there was no duplicate")
            return False
        print(f"  no duplicate -> no objection, over {clean['a']} + {clean['b']} files")

        caught = 0
        for label, body in (("identical", "x = 1\n"), ("drifted", "x = 2\n")):
            open(os.path.join(two, "only_here.py"), "w").write(body)
            landed = os.path.exists(os.path.join(two, "only_here.py"))
            if not landed:
                print(f"  INJECTION FAILED TO LAND: {label}")
                continue
            r = report(one, two, quiet=True)
            if r["shared"]:
                caught += 1
                print(f"  caught: {label:10s} -> {r['findings'][0][1]}")
            else:
                print(f"  MISSED: {label}")
        print(f"\n  injected 2 duplicates, caught {caught}")
        return caught == 2
    finally:
        shutil.rmtree(base, ignore_errors=True)


def main(argv):
    args = [a for a in argv[1:] if not a.startswith("--")]
    if "--self-test" in argv:
        print("self-test: can this checker reject?")
        if not self_test():
            print("\nthe checker is not refutable yet; fix it before trusting a clean run")
            return 2
        print()
    dir_a = args[0] if len(args) > 0 else DEFAULT_A
    dir_b = args[1] if len(args) > 1 else DEFAULT_B
    return 1 if report(dir_a, dir_b)["shared"] else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
