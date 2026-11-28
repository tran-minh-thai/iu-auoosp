# SPDX-License-Identifier: MIT
"""Inject faults into inventory_results.py and check that it catches each one.

Six checks all reporting ok is worth nothing until each has been made to fail on
purpose. The case that matters most is the third: a run written today with no
provenance must fail even though thirty-six historical ones are exempt, or the
exemption file quietly becomes a way to stop the check working.
"""

import csv
import json
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
CHECKER = HERE / "inventory_results.py"

TREES = {"iuno-results": "measurement",
         "results-probe": "probe",
         "results-invariant": "invariant"}

RUN_SH = 'EXPERIMENTS="\nablation               RunAblation              ablate\n"\n'
YAML = "  SC8:\n    runner: iuauoosp.cli.RunAblation\n"

META = {"git_commit": "a" * 40, "code_sha256": "b" * 16, "os_name": "Linux",
        "java_version": "21", "max_heap_bytes": 8589934592}


def write_run(root, tree, run_id, scenario="ablation", dataset="BMS1",
              meta=META, columns="scenario,dataset,arm_mean_ms", values=None):
    run = root / tree / run_id
    run.mkdir(parents=True, exist_ok=True)
    (run / "run_meta.json").write_text(json.dumps(meta), encoding="utf-8")
    row = values if values is not None else f"{scenario},{dataset},12.5"
    (run / "raw_results.csv").write_text(f"{columns}\n{row}\n", encoding="utf-8")
    return run


def build(root):
    root.mkdir(parents=True, exist_ok=True)
    (root / "run.sh").write_text(RUN_SH, encoding="utf-8")
    (root / "scenarios").mkdir(exist_ok=True)
    (root / "scenarios/scenarios.yaml").write_text(YAML, encoding="utf-8")
    for tree, role in TREES.items():
        directory = root / tree
        directory.mkdir(exist_ok=True)
        (directory / ".artifact-tree").write_text(f"tree\n\nrole: {role}\n",
                                                  encoding="utf-8")
    write_run(root, "iuno-results", "ablation_one")
    write_run(root, "iuno-results", "ablation_two", dataset="SIGN")
    write_run(root, "results-invariant", "ablation_counts",
              columns="scenario,dataset,candidates", values="ablation,BMS1,153")
    return root


def run(root):
    result = subprocess.run([sys.executable, str(CHECKER), "--repo", str(root)],
                            capture_output=True, text=True)
    return result.returncode, result.stdout + result.stderr


def case(name, mutate, expect_code, expect_text):
    root = pathlib.Path(tempfile.mkdtemp()) / "repo"
    try:
        build(root)
        note = mutate(root) if mutate else "none"
        code, output = run(root)
        ok = code == expect_code and expect_text in output
        print(f"  {'PASS' if ok else 'FAIL'}  {name}")
        print(f"          injected: {note}")
        if not ok:
            print(f"          exit {code} (wanted {expect_code}), "
                  f"wanted text {expect_text!r}")
            print(f"          got: {output.strip()[:400]}")
        return ok
    finally:
        shutil.rmtree(root.parent, ignore_errors=True)


def duplicate(root):
    shutil.copytree(root / "iuno-results/ablation_one",
                    root / "iuno-results/resent/ablation_one")
    return "stored ablation_one a second time under another parent"


def corrupt_meta(root):
    path = root / "iuno-results/ablation_one/run_meta.json"
    path.write_text('{"sequence_file": "C:\\iu\\BMS1.seq"}', encoding="utf-8")
    return "wrote a Windows path into run_meta.json without escaping it"


def fresh_without_provenance(root):
    write_run(root, "iuno-results", "ablation_new", meta={"os_name": "Linux"})
    return "added a run recording neither a commit nor a code digest"


def exempt_the_fresh_one(root):
    """The exemption must name bytes, so it cannot cover a different run."""
    fresh_without_provenance(root)
    with (root / "UNTRACEABLE_RUNS.tsv").open("w", newline="") as handle:
        writer = csv.writer(handle, delimiter="\t")
        writer.writerow(["run_id", "tree", "content_digest", "has_timing",
                         "scenarios", "reason"])
        writer.writerow(["ablation_new", "iuno-results", "0" * 16, "no",
                         "ablation", "claimed historical"])
    return "exempted the new run by name but with the wrong content digest"


def timing_in_invariant(root):
    write_run(root, "results-invariant", "ablation_timed",
              columns="scenario,dataset,arm_mean_ms", values="ablation,BMS1,9.9")
    return "put a timing column in the tree whose role forbids one"


def unknown_scenario(root):
    write_run(root, "results-probe", "adhoc_probe", scenario="SOME-PROBE")
    return "added a run naming a scenario in neither registry"


def stale_exemption(root):
    with (root / "UNTRACEABLE_RUNS.tsv").open("w", newline="") as handle:
        writer = csv.writer(handle, delimiter="\t")
        writer.writerow(["run_id", "tree", "content_digest", "has_timing",
                         "scenarios", "reason"])
        writer.writerow(["gone", "results-probe", "f" * 16, "no", "", "drifted"])
    return "left an exemption for a run that is not in the trees"


def stale_index(root):
    """A checked-in index that no longer matches is the reason it is checked."""
    (root / "RESULTS_INDEX.tsv").write_text(
        "tree\trole\trun_id\n" + "iuno-results\tmeasurement\tgone\n",
        encoding="utf-8")
    return "left a RESULTS_INDEX.tsv describing runs that are not there"


def current_index_passes(root):
    """Writing the index then checking it must not report drift."""
    subprocess.run([sys.executable, str(CHECKER), "--repo", str(root),
                    "--out", str(root / "RESULTS_INDEX.tsv")],
                   capture_output=True, text=True)
    return "generated RESULTS_INDEX.tsv from these same trees"


def no_trees(root):
    for tree in TREES:
        (root / tree / ".artifact-tree").unlink()
    return "removed every .artifact-tree marker"


def main():
    results = [
        case("baseline: a clean set of trees reports every check ok",
             None, 0, "unregistered"),
        case("the same run under two parents is reported",
             duplicate, 1, "FAIL  duplicate"),
        case("a run_meta.json that no reader parses is reported",
             corrupt_meta, 1, "FAIL  unreadable"),
        case("a NEW run with no provenance fails despite the exemption file",
             fresh_without_provenance, 1, "FAIL  no-provenance"),
        case("an exemption with the wrong digest does not cover the run",
             exempt_the_fresh_one, 1, "FAIL  no-provenance"),
        case("a timing in the invariant tree is reported",
             timing_in_invariant, 1, "FAIL  role-breach"),
        case("a scenario in neither registry is reported",
             unknown_scenario, 1, "FAIL  unregistered"),
        case("an exemption matching no run is reported",
             stale_exemption, 1, "FAIL  stale-exemption"),
        case("a checked-in index that no longer matches is reported",
             stale_index, 1, "FAIL  stale-index"),
        case("a freshly generated index reports no drift",
             current_index_passes, 0, "ok    stale-index"),
        case("no artifact tree at all is refused, not called clean",
             no_trees, 2, "nothing to inventory"),
    ]
    print()
    print(f"  {sum(results)}/{len(results)} cases behaved as specified")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
