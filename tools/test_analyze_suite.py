# SPDX-License-Identifier: MIT
"""Inject faults into analyze_suite.py's choice of suite and check each is caught.

The fixture is built so that every wrong rule picks a different suite than the
right one. The imported suite "GAUPC-import" is added FIRST and touched again
LAST, and "20260902-late" is added last:

    by name                 -> GAUPC-import   (letters sort after digits)
    by newest commit        -> GAUPC-import   (it was touched last)
    by the commit adding it -> 20260902-late  (the rule)

so a pass on the first case cannot come from either of the other two rules.

    python3 tools/test_analyze_suite.py                  # this analyzer
    python3 tools/test_analyze_suite.py OTHER_ANALYZER   # another version
"""

import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
ANALYZER = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else \
    HERE / "analyze_suite.py"

MEASUREMENT = "iuno-results"
META = {"git_commit": "a" * 40, "git_tree": "clean", "scenario": "ablation"}

# Fixed identity and dates, so the order of commits is the order of the steps
# below and nothing depends on the machine running the test.
GIT_ENV = {"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.org",
           "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.org"}


def git(root, *args, when=None):
    env = dict(os.environ, **GIT_ENV)
    if when is not None:
        env["GIT_AUTHOR_DATE"] = env["GIT_COMMITTER_DATE"] = f"{when} +0000"
    subprocess.run(["git", "-C", str(root), *args], env=env, check=True,
                   capture_output=True)


def write_suite(root, name, runs=1):
    suite = root / MEASUREMENT / name
    suite.mkdir(parents=True, exist_ok=True)
    for i in range(runs):
        run = suite / f"ablation_{i}"
        run.mkdir(exist_ok=True)
        (run / "run_meta.json").write_text(json.dumps(META), encoding="utf-8")
    if runs == 0:
        (suite / "runs.tsv").write_text("experiment\texit_code\n", encoding="utf-8")


def commit(root, message, when):
    git(root, "add", "-A")
    git(root, "commit", "-q", "-m", message, when=when)


def build(root):
    root.mkdir(parents=True)
    git(root, "init", "-q")
    for tree, role in ((MEASUREMENT, "measurement"), ("results-probe", "probe")):
        (root / tree).mkdir()
        (root / tree / ".artifact-tree").write_text(f"tree\n\nrole: {role}\n",
                                                    encoding="utf-8")
    write_suite(root, "GAUPC-import")
    commit(root, "import", 1_700_000_000)
    write_suite(root, "20260901-mid")
    commit(root, "mid", 1_700_000_100)
    write_suite(root, "20260902-late")
    commit(root, "late", 1_700_000_200)
    (root / MEASUREMENT / "GAUPC-import" / "README.md").write_text("note\n",
                                                                   encoding="utf-8")
    commit(root, "touch the imported suite", 1_700_000_300)
    return root


def run(root, *arguments):
    elsewhere = pathlib.Path(tempfile.mkdtemp())
    try:
        args = list(arguments) or ["--repo", str(root)]
        result = subprocess.run([sys.executable, str(ANALYZER), *args],
                                cwd=elsewhere, capture_output=True, text=True)
        return result.returncode, result.stdout + result.stderr
    finally:
        shutil.rmtree(elsewhere, ignore_errors=True)


def case(name, mutate, expect_code, expect_texts, arguments=None, forbid=()):
    root = pathlib.Path(tempfile.mkdtemp()) / "repo"
    try:
        build(root)
        note = mutate(root) if mutate else "none"
        code, output = run(root, *(arguments(root) if arguments else []))
        missing = [t for t in expect_texts if t not in output]
        present = [t for t in forbid if t in output]
        ok = code == expect_code and not missing and not present
        print(f"  {'PASS' if ok else 'FAIL'}  {name}")
        print(f"          injected: {note}")
        if not ok:
            print(f"          exit {code} (wanted {expect_code}), missing {missing}, "
                  f"unexpected {present}")
            print(f"          got: {output.strip()[:400]}")
        return ok
    finally:
        shutil.rmtree(root.parent, ignore_errors=True)


def uncommitted_newest(root):
    write_suite(root, "20260903-local")
    return "a suite produced locally and not committed yet"


def empty_latest(root):
    write_suite(root, "20260904-failed", runs=0)
    commit(root, "a suite with no run", 1_700_000_400)
    return "the newest suite holds a suite log but no run"


def no_measurement_role(root):
    marker = root / MEASUREMENT / ".artifact-tree"
    marker.write_text("tree\n\nrole: probe\n", encoding="utf-8")
    return "no marker declares the measurement role"


def not_a_checkout(root):
    shutil.rmtree(root / ".git")
    return "removed .git, so no suite has a commit to be ordered by"


def main():
    print(f"analyzer: {ANALYZER}")
    late = f"{MEASUREMENT}/20260902-late"
    results = [
        case("bare run from another directory reads the suite added last", None, 0,
             ["Chosen     : latest of 3 suites", late, "Runs found : 1"],
             forbid=["GAUPC-import"]),
        case("a suite not yet committed counts as the latest", uncommitted_newest, 0,
             ["not yet committed", "20260903-local"]),
        case("an empty latest suite is reported, not skipped", empty_latest, 1,
             ["20260904-failed", "No run found under"], forbid=[late]),
        case("no measurement role is a refusal naming the marker",
             no_measurement_role, 1, ["role: measurement", "found 0"]),
        case("no git history is a refusal, not a guess", not_a_checkout, 1,
             ["git cannot read the history"]),
        case("an explicit suite is read as given", None, 0,
             ["Runs found : 1", "GAUPC-import"], forbid=["Chosen"],
             arguments=lambda root: [str(root / MEASUREMENT / "GAUPC-import")]),
        case("an explicit suite that is not there is named", None, 1,
             ["not a directory:", "no-such-suite"],
             arguments=lambda root: [str(root / MEASUREMENT / "no-such-suite")]),
    ]
    failed = results.count(False)
    print(f"\n{len(results) - failed}/{len(results)} cases behaved as required")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
