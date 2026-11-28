# SPDX-License-Identifier: MIT
"""Emit the commands for the cells that have not been measured yet.

Read, do not hand-write. The list of missing cells changes every time an
artifact lands or a filter is tightened, so a hand-written command file is stale
the moment it is saved. This reads four sources and prints commands:

  1. run.sh          -- the experiment names that can actually be launched, and
                        the class each one resolves to. An experiment absent
                        from that table has no runnable path however many
                        classes exist on disk.
  2. the CLI classes -- whether each writes machine_invariant true or false.
                        That decides where the run belongs: false means the
                        number is only valid from the measurement machine.
  3. the artifacts   -- which (experiment, database) cells actually produced
                        results, and in which tree. This is the authority.
  4. every runs.tsv  -- which cells exited zero. Kept as a cross-check only,
                        because an exit code is something an artifact does not
                        carry, but reported separately: see below.

WHY THE ARTIFACTS AND NOT THE LOG. An earlier version of this file counted only
runs.tsv and reported 82 missing cells, of which 80 had artifacts sitting in the
measurement tree. Every one of those commands would have spent measurement time
redoing finished work. The cause: runs.tsv is written by the suite runner alone,
so a cell measured by calling run.sh directly leaves no line in it. The log
answers "what did the suite record", which is not the question. Artifacts answer
"what was measured", which is.

A cell counts as covered when an artifact carries its experiment and its
database in a tree whose role permits that experiment. Roles are read from the
`role:` line of each tree's `.artifact-tree` marker, never inferred from the
directory name: a tree that does not declare a role is refused rather than
guessed at, because guessing is how a probe number reaches a timing table.

Artifacts name their experiment in two vocabularies. Runs launched through
run.sh write the experiment name; older runs write the scenario code from
scenarios.yaml. Both are resolved, the second through the class each scenario
names, so a cell measured before the rename still counts.

Both directions matter. A missing cell means the campaign closes nothing; a
cell that already succeeded means the campaign spends measurement time redoing
finished work. Report both, and print the denominator for each -- a count with
no denominator cannot be told apart from a count over nothing.

Exit codes: 0 nothing missing, 1 something missing, 2 the sources disagree.
"""
import argparse
import collections
import csv
import json
import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
# Both are rebound by main() when --repo names another tree. A checker that
# cannot be pointed at controlled input cannot have faults injected into it,
# and a checker nobody has injected a fault into has not been shown to catch
# anything.
REPO = HERE.parent
PROJECT = REPO.parent

# Datasets a machine-dependent sweep should cover. Kept explicit rather than
# "every .seq on disk": the COVSEG family is a constructed length sweep for one
# specific figure, and folding it into every experiment would multiply the
# campaign without answering anything new.
CORE_DATABASES = [
    "COV_ivtcov", "DNA1_gnomad", "ONLINE_RETAIL_II_QTY",
    "ONLINE_RETAIL_II_ALL", "baby", "SIGN", "BMS1", "FIFA",
]

# Experiments that build their own inputs and take no dataset argument.
SELF_CONTAINED = {"correctness", "worst-case"}

# Runs only on the upstream authors' own file, which the suite fetches.
EXTERNAL_ONLY = {"external-baseline"}

MARKER = ".artifact-tree"

# Which tree roles may satisfy which kind of experiment. A machine-dependent
# number is only valid from the measurement machine; a machine-independent one
# is as good from a laptop, so any tree carries it.
ROLES_FOR_MACHINE_DEPENDENT = {"measurement"}
ROLES_FOR_MACHINE_INVARIANT = {"measurement", "invariant", "probe"}


def experiments_from_run_sh():
    """Name -> class, taken from the table run.sh actually dispatches on."""
    text = (REPO / "run.sh").read_text(encoding="utf-8")
    block = re.search(r'EXPERIMENTS="\n(.*?)\n"', text, re.S)
    if not block:
        print("run.sh: could not find the EXPERIMENTS table", file=sys.stderr)
        sys.exit(2)
    table = {}
    for line in block.group(1).splitlines():
        parts = line.split()
        if len(parts) >= 2:
            table[parts[0]] = parts[1]
    return table


def invariance(class_name):
    """True, False, or None when the class does not say."""
    path = REPO / "core/src/main/java/iuauoosp/cli" / f"{class_name}.java"
    if not path.exists():
        return "no-source"
    found = re.search(r'machine_invariant"\s*,\s*(true|false)',
                      path.read_text(encoding="utf-8"))
    return None if not found else found.group(1) == "true"


def tree_roles():
    """Directory -> declared role, for every tree carrying the marker.

    The role is read, not inferred. A tree whose marker names no role is
    returned as None so the caller can refuse it by name in its message,
    rather than silently treating it as one of the good ones.
    """
    roles = {}
    for marker in REPO.glob(f"*/{MARKER}"):
        found = re.search(r"^role:\s*(\S+)", marker.read_text(encoding="utf-8"), re.M)
        roles[marker.parent.name] = found.group(1) if found else None
    return roles


# A self-contained experiment builds its own input, so its rows carry no
# dataset. Filing them under this key keeps them countable; no dataset is ever
# named "-", so it cannot collide with a real one.
NO_DATASET = "-"


def scenario_aliases(class_of):
    """Scenario code -> experiment name, through the class each one runs.

    Artifacts written before the experiments were named carry the scenario code
    in the scenario column. Resolving them matters: without it every such cell
    reads as missing and the campaign redoes it.
    """
    path = REPO / "scenarios" / "scenarios.yaml"
    if not path.exists():
        return {}, set()
    by_class = collections.defaultdict(list)
    for name, klass in class_of.items():
        by_class[klass].append(name)
    alias = {}
    every_code = set()
    text = path.read_text(encoding="utf-8")
    for block in re.finditer(r"^  ([A-Za-z0-9_.-]+):\n((?:    .*\n|\n)*)", text, re.M):
        code, body = block.group(1), block.group(2)
        every_code.add(code)
        runner = re.search(r"runner:\s*(\S+)", body)
        if not runner or runner.group(1) in ("none", "None"):
            continue
        names = by_class.get(runner.group(1).split(".")[-1], [])
        # A class that two experiments share cannot be resolved from the code
        # alone, so leave those out rather than crediting the wrong cell.
        if len(names) == 1:
            alias[code] = names[0]
    return alias, every_code


def artifact_cells(known, alias, roles):
    """(experiment, database) -> set of tree roles that carry it.

    Both artifact formats are read. The JSON one exists because three scenarios
    run from Python tools rather than the CLI, and a scan that only globbed
    raw_results.csv missed all ten of their runs.
    """
    covered = collections.defaultdict(set)
    files = rows = 0
    unresolved = collections.Counter()
    for tree, role in roles.items():
        base = REPO / tree
        for path in list(base.rglob("raw_results.csv")) + list(base.rglob("raw_results.json")):
            files += 1
            records = []
            try:
                if path.suffix == ".csv":
                    with path.open(newline="", errors="replace") as handle:
                        records = list(csv.DictReader(handle))
                else:
                    loaded = json.loads(path.read_text(errors="replace"))
                    records = loaded if isinstance(loaded, list) else [loaded]
            except Exception:
                continue
            for record in records:
                if not isinstance(record, dict):
                    continue
                rows += 1
                raw = record.get("scenario")
                if not raw:
                    continue
                # An empty string is what the CLI writes for an experiment that
                # takes no dataset. Dropping those rows made correctness read as
                # never run while twelve of its rows sat in the measurement tree.
                dataset = record.get("dataset") or NO_DATASET
                name = raw if raw in known else alias.get(raw)
                if not name:
                    unresolved[raw] += 1
                    continue
                covered[(name, dataset)].add(role)
    return covered, files, rows, unresolved


def logged_cells():
    """Cells that exited zero according to the suite log, with a denominator."""
    done = set()
    logs = lines = 0
    for log in PROJECT.rglob("runs.tsv"):
        logs += 1
        for index, line in enumerate(
                log.read_text(encoding="utf-8", errors="replace").splitlines()):
            if index == 0:
                continue
            lines += 1
            field = line.split("\t")
            if len(field) >= 3 and field[2] == "0":
                done.add((field[0], field[1]))
    return done, logs, lines


def main():
    global REPO, PROJECT
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", help="root to read instead of this checkout, "
                                       "for exercising the checker on known input")
    arguments = parser.parse_args()
    if arguments.repo:
        REPO = pathlib.Path(arguments.repo).resolve()
        PROJECT = REPO.parent

    class_of = experiments_from_run_sh()
    roles = tree_roles()
    undeclared = sorted(name for name, role in roles.items() if role is None)
    if undeclared:
        print(f"REFUSED: {len(undeclared)} artifact tree(s) declare no role in "
              f"their {MARKER} marker: {', '.join(undeclared)}", file=sys.stderr)
        print("         Add a 'role:' line naming measurement, probe, or "
              "invariant. Guessing from the directory name is how a probe "
              "number reaches a timing table.", file=sys.stderr)
        return 2
    if not roles:
        print(f"REFUSED: no artifact tree carries a {MARKER} marker under "
              f"{REPO}, so there is nothing to count coverage against.",
              file=sys.stderr)
        return 2

    alias, every_code = scenario_aliases(class_of)
    covered, files, rows, unresolved = artifact_cells(set(class_of), alias, roles)
    logged, logs, log_lines = logged_cells()

    print(f"# {len(class_of)} experiments in run.sh, "
          f"{len(roles)} artifact trees ({', '.join(f'{k}={v}' for k, v in sorted(roles.items()))})")
    print(f"# {files} artifact files read, {rows} rows, "
          f"{len(covered)} distinct cells covered, "
          f"{len(alias)} scenario codes resolved to experiment names")
    # Two reasons a row cannot be credited, and they mean different things. A
    # scenario that scenarios.yaml knows but run.sh cannot launch is a real run
    # with no command to reproduce it; a scenario in neither registry is an
    # ad-hoc name nobody declared. Reporting them as one bucket said "in neither
    # registry" about three codes that are in scenarios.yaml.
    no_command = {k: v for k, v in unresolved.items() if k in every_code}
    nowhere = {k: v for k, v in unresolved.items() if k not in every_code}
    for label, bucket in (("declared in scenarios.yaml but not launchable "
                           "from run.sh, so no command reproduces them",
                           no_command),
                          ("named in neither registry", nowhere)):
        if not bucket:
            continue
        top = ", ".join(f"{k}x{v}" for k, v in
                        sorted(bucket.items(), key=lambda kv: -kv[1])[:5])
        print(f"# {sum(bucket.values())} rows across {len(bucket)} scenarios "
              f"{label}: {top}")
    print(f"# suite log, cross-check only: {logs} runs.tsv, {log_lines} lines, "
          f"{len(logged)} cells at exit 0")

    on_machine, here, unknown = [], [], []
    redundant = 0
    for name in sorted(class_of):
        if name in EXTERNAL_ONLY:
            continue
        state = invariance(class_of[name])
        if state == "no-source":
            print(f"# {name}: no class {class_of[name]}.java -- run.sh would fail",
                  file=sys.stderr)
            return 2
        targets = [NO_DATASET] if name in SELF_CONTAINED else CORE_DATABASES
        allowed = (ROLES_FOR_MACHINE_INVARIANT if state
                   else ROLES_FOR_MACHINE_DEPENDENT)
        missing = []
        for database in targets:
            hits = covered.get((name, database), set())
            if hits & allowed:
                redundant += 1
            else:
                missing.append(database)
        if not missing:
            continue
        row = (name, missing, len(targets))
        (unknown if state is None else on_machine if not state else here).append(row)

    def show(title, rows_, note):
        if not rows_:
            return
        total = sum(len(m) for _, m, _ in rows_)
        print(f"\n## {title}: {len(rows_)} experiments, {total} cells")
        print(f"#  {note}")
        for name, missing, out_of in sorted(rows_):
            print(f"#  {name}: {len(missing)}/{out_of} missing")

    show("RUN ON THE MEASUREMENT MACHINE", on_machine,
         "machine_invariant=false -- the number is only valid from that machine")
    show("RUN ANYWHERE", here,
         "machine_invariant=true -- a laptop run of these is as good")
    show("UNDECLARED", unknown,
         "the class never says; treat as machine-dependent until it does")

    every = on_machine + here + unknown
    total_cells = sum(len(m) for _, m, _ in every)
    print(f"\n# {redundant} cells already covered and deliberately not listed; "
          f"{total_cells} cells missing")
    if not every:
        print("# nothing to run")
        return 0

    print("\n# --- commands ---")
    for name, missing, _ in sorted(every):
        if name in SELF_CONTAINED:
            print(f'IUOO_EXPERIMENTS="{name}" '
                  f'IUOO_DATABASES="{CORE_DATABASES[0]}" bash run_all_experiments.sh')
        else:
            print(f'IUOO_EXPERIMENTS="{name}" '
                  f'IUOO_DATABASES="{" ".join(sorted(missing))}" '
                  f'bash run_all_experiments.sh')
    return 1


if __name__ == "__main__":
    sys.exit(main())
