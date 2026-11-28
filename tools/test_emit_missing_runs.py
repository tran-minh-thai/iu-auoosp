# SPDX-License-Identifier: MIT
"""Inject faults into emit_missing_runs.py and check that it catches each one.

A checker nobody has injected a fault into has not been shown to catch anything.
The real case this guards: the previous generator counted a log that only one
runner wrote, and reported 82 missing cells of which 80 had artifacts. It exited
1 and looked like it was working the whole time.

Each case builds a small tree, injects one fault, and asserts on the exit code
and on the text. The baseline case matters as much as the faults: a checker that
reports everything missing catches every fault and is still useless.
"""

import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
CHECKER = HERE / "emit_missing_runs.py"

RUN_SH = '''#!/usr/bin/env bash
EXPERIMENTS="
ablation               RunAblation              ablate one optimisation at a time
correctness            RunCorrectness           generates its own inputs
regime-probe           RunProbes                which regime is this database in
"
'''

DEPENDENT = 'metadata.put("machine_invariant", false);'
INVARIANT = 'metadata.put("machine_invariant", true);'

TREES = {
    "iuno-results": "measurement",
    "results-probe": "probe",
    "results-invariant": "invariant",
}

DATABASES = ["COV_ivtcov", "DNA1_gnomad", "ONLINE_RETAIL_II_QTY",
             "ONLINE_RETAIL_II_ALL", "baby", "SIGN", "BMS1", "FIFA"]


def build(root):
    """A tree where every cell is covered, so any fault shows as a change."""
    root.mkdir(parents=True, exist_ok=True)
    (root / "run.sh").write_text(RUN_SH, encoding="utf-8")
    classes = root / "core/src/main/java/iuauoosp/cli"
    classes.mkdir(parents=True, exist_ok=True)
    (classes / "RunAblation.java").write_text(DEPENDENT, encoding="utf-8")
    (classes / "RunProbes.java").write_text(DEPENDENT, encoding="utf-8")
    (classes / "RunCorrectness.java").write_text(INVARIANT, encoding="utf-8")
    (root / "scenarios").mkdir(exist_ok=True)
    (root / "scenarios/scenarios.yaml").write_text(
        "scenarios:\n  SC8:\n    runner: iuauoosp.cli.RunAblation\n",
        encoding="utf-8")
    for tree, role in TREES.items():
        directory = root / tree
        directory.mkdir(exist_ok=True)
        (directory / ".artifact-tree").write_text(
            f"Artifact tree.\n\nrole: {role}\n", encoding="utf-8")
    write_cells(root, "iuno-results", "ablation", DATABASES)
    write_cells(root, "iuno-results", "regime-probe", DATABASES)
    write_cells(root, "iuno-results", "correctness", [""])
    return root


def write_cells(root, tree, experiment, databases):
    for database in databases:
        run = root / tree / f"{experiment}_{database or 'self'}"
        run.mkdir(parents=True, exist_ok=True)
        (run / "raw_results.csv").write_text(
            f"scenario,dataset,value\n{experiment},{database},1\n",
            encoding="utf-8")


def run(root):
    result = subprocess.run(
        [sys.executable, str(CHECKER), "--repo", str(root)],
        capture_output=True, text=True)
    return result.returncode, result.stdout + result.stderr


def case(name, mutate, expect_code, expect_text):
    root = pathlib.Path(tempfile.mkdtemp()) / "repo"
    try:
        build(root)
        note = mutate(root) if mutate else "none"
        code, output = run(root)
        code_ok = code == expect_code
        text_ok = expect_text in output
        status = "PASS" if code_ok and text_ok else "FAIL"
        print(f"  {status}  {name}")
        print(f"          injected : {note}")
        print(f"          exit     : {code} (wanted {expect_code})"
              f"{'' if code_ok else '   <-- wrong'}")
        if not text_ok:
            print(f"          wanted text: {expect_text!r}")
            print(f"          got: {output.strip()[:400]}")
        return code_ok and text_ok
    finally:
        shutil.rmtree(root.parent, ignore_errors=True)


def drop_one_cell(root):
    target = root / "iuno-results/ablation_FIFA"
    shutil.rmtree(target)
    return "removed the ablation x FIFA artifact"


def move_to_probe(root):
    """A machine-dependent cell covered only by a probe run.

    This is the fault that matters most: the artifact exists, the count looks
    healthy, and the number is not one the paper may quote.
    """
    source = root / "iuno-results/ablation_BMS1"
    destination = root / "results-probe/ablation_BMS1"
    shutil.move(str(source), str(destination))
    return "moved ablation x BMS1 from the measurement tree to the probe tree"


def strip_role(root):
    marker = root / "results-probe/.artifact-tree"
    marker.write_text("Artifact tree.\n", encoding="utf-8")
    return "removed the role: line from the probe tree marker"


def remove_all_trees(root):
    for tree in TREES:
        (root / tree / ".artifact-tree").unlink()
    return "removed every .artifact-tree marker"


def blank_dataset(root):
    """The fault that hid twelve correctness rows in the real repository."""
    path = root / "iuno-results/correctness_self/raw_results.csv"
    path.write_text("scenario,dataset,value\ncorrectness,,1\n", encoding="utf-8")
    return "left the dataset column empty on the self-contained experiment"


def main():
    results = [
        case("baseline: a fully covered tree reports nothing missing",
             None, 0, "0 cells missing"),
        case("a cell with no artifact is reported missing",
             drop_one_cell, 1, "ablation: 1/8 missing"),
        case("a machine-dependent cell covered only by a probe run",
             move_to_probe, 1, "ablation: 1/8 missing"),
        case("a tree whose marker declares no role is refused",
             strip_role, 2, "declare no role"),
        case("no artifact tree at all is refused, not reported as clean",
             remove_all_trees, 2, "nothing to count coverage against"),
        case("a self-contained experiment still counts with a blank dataset",
             blank_dataset, 0, "0 cells missing"),
    ]
    print()
    print(f"  {sum(results)}/{len(results)} cases behaved as specified")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
