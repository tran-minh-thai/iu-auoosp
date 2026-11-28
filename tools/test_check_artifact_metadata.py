# SPDX-License-Identifier: MIT
"""Inject faults into check_artifact_metadata.py and check that it catches each one.

The checker once defaulted to a relative "results" directory that exists
nowhere, so a bare run reported "no run_meta.json anywhere" and verified
nothing. The first case below is that regression: it runs the checker from an
unrelated working directory and requires it to find the trees of the checkout.

    python3 tools/test_check_artifact_metadata.py                # this checker
    python3 tools/test_check_artifact_metadata.py OTHER_CHECKER  # another version
"""

import json
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
CHECKER = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else \
    HERE / "check_artifact_metadata.py"

TREES = ("iuno-results", "results-probe", "results-invariant")

FIXED = {"git_commit": "a" * 40, "git_tree": "clean"}
LEGACY = {"git_commit": "unknown"}


def write_meta(root, relative, meta=None, raw=None):
    run = root / relative
    run.mkdir(parents=True, exist_ok=True)
    text = raw if raw is not None else json.dumps(meta)
    (run / "run_meta.json").write_text(text, encoding="utf-8")


def build(root):
    for tree in TREES:
        (root / tree).mkdir(parents=True)
        (root / tree / ".artifact-tree").write_text("tree\n", encoding="utf-8")
    write_meta(root, "iuno-results/run_a", FIXED)
    write_meta(root, "results-invariant/run_b", FIXED)
    write_meta(root, "results-probe/run_c", LEGACY)
    return root


def run(root, *arguments):
    # Run from a directory that is neither the checkout nor its parent: the
    # result must not depend on where the command is typed.
    elsewhere = pathlib.Path(tempfile.mkdtemp())
    try:
        args = list(arguments) or ["--repo", str(root)]
        result = subprocess.run([sys.executable, str(CHECKER), *args],
                                cwd=elsewhere, capture_output=True, text=True)
        return result.returncode, result.stdout + result.stderr
    finally:
        shutil.rmtree(elsewhere, ignore_errors=True)


def case(name, mutate, expect_code, expect_texts, arguments=None):
    root = pathlib.Path(tempfile.mkdtemp()) / "repo"
    try:
        build(root)
        note = mutate(root) if mutate else "none"
        code, output = run(root, *(arguments(root) if arguments else []))
        missing = [t for t in expect_texts if t not in output]
        ok = code == expect_code and not missing
        print(f"  {'PASS' if ok else 'FAIL'}  {name}")
        print(f"          injected: {note}")
        if not ok:
            print(f"          exit {code} (wanted {expect_code}), missing text {missing}")
            print(f"          got: {output.strip()[:400]}")
        return ok
    finally:
        shutil.rmtree(root.parent, ignore_errors=True)


def unparseable_fixed(root):
    write_meta(root, "iuno-results/run_bad",
               raw='{"git_tree": "clean", "sequence_file": "C:\\iu\\BMS1.seq"}')
    return "a post-fix run_meta.json with an unescaped Windows path"


def fixed_without_commit(root):
    write_meta(root, "results-invariant/run_nocommit",
               {"git_commit": "unknown", "git_tree": "clean"})
    return "a post-fix run whose git_commit is the conflated value 'unknown'"


def new_tree(root):
    (root / "results-extra").mkdir()
    (root / "results-extra" / ".artifact-tree").write_text("tree\n", encoding="utf-8")
    write_meta(root, "results-extra/run_nocommit",
               {"git_commit": None, "git_tree": "clean"})
    return "a new marked tree, named in no list, holding a run with no commit"


def unmarked_directory(root):
    write_meta(root, "scratch/run_nocommit", {"git_commit": None, "git_tree": "clean"})
    return "a faulty run in a directory with no marker (out of scope)"


def no_marker(root):
    for tree in TREES:
        (root / tree / ".artifact-tree").unlink()
    return "removed every .artifact-tree marker"


def main():
    print(f"checker: {CHECKER}")
    results = [
        case("bare run from another directory finds all three trees", None, 0,
             ["run_meta.json files found : 3", "legacy, predating the fix          : 1",
              "PASS"]),
        case("post-fix unparseable metadata fails", unparseable_fixed, 1,
             ["unparseable, not excused           : 1"]),
        case("post-fix metadata without a commit fails", fixed_without_commit, 1,
             ["post-fix but no usable git_commit  : 1"]),
        case("a tree is found by its marker, not by its name", new_tree, 1,
             ["results-extra", "post-fix but no usable git_commit  : 1"]),
        case("an unmarked directory is not an artifact tree", unmarked_directory, 0,
             ["run_meta.json files found : 3", "PASS"]),
        case("no marker anywhere is a failure, not a pass", no_marker, 1,
             [".artifact-tree marker"]),
        case("an explicit directory that is not there is named", None, 1,
             ["not a directory:", "no-such-dir"],
             arguments=lambda root: [str(root / "no-such-dir")]),
        case("an explicit directory is checked instead of the trees", None, 0,
             ["run_meta.json files found : 1", "PASS"],
             arguments=lambda root: [str(root / "iuno-results")]),
    ]
    failed = results.count(False)
    print(f"\n{len(results) - failed}/{len(results)} cases behaved as required")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
