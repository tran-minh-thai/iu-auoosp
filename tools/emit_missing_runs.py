"""Emit the commands for the cells that have not been measured yet.

Read, do not hand-write. The list of missing cells changes every time an
artifact lands or a filter is tightened, so a hand-written command file is stale
the moment it is saved. This reads three sources and prints commands:

  1. run.sh          -- the experiment names that can actually be launched, and
                        the class each one resolves to. An experiment absent
                        from that table has no runnable path however many
                        classes exist on disk.
  2. the CLI classes -- whether each writes machine_invariant true or false.
                        That decides where the run belongs: false means the
                        number is only valid from the measurement machine.
  3. every runs.tsv  -- which (experiment, database) cells already exited zero,
                        anywhere in the project.

Both directions matter. A missing cell means the campaign closes nothing; a
cell that already succeeded means the campaign spends measurement time redoing
finished work. Report both, and print the denominator for each.

Exit codes: 0 nothing missing, 1 something missing, 2 the sources disagree.
"""
import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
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


def completed_cells():
    """(experiment, database) pairs that exited zero, from every run log."""
    done = set()
    logs = 0
    for log in PROJECT.rglob("runs.tsv"):
        logs += 1
        for index, line in enumerate(
                log.read_text(encoding="utf-8", errors="replace").splitlines()):
            if index == 0:
                continue
            field = line.split("\t")
            if len(field) >= 3 and field[2] == "0":
                done.add((field[0], field[1]))
    return done, logs


def main():
    table = experiments_from_run_sh()
    done, logs = completed_cells()
    print(f"# {len(table)} experiments in run.sh, {logs} run logs read, "
          f"{len(done)} cells already at exit 0")

    on_machine, here, undeclared = [], [], []
    for name in sorted(table):
        if name in EXTERNAL_ONLY:
            continue
        state = invariance(table[name])
        if state == "no-source":
            print(f"# {name}: no class {table[name]}.java -- run.sh would fail",
                  file=sys.stderr)
            sys.exit(2)
        targets = ["-"] if name in SELF_CONTAINED else CORE_DATABASES
        missing = [d for d in targets if (name, d) not in done]
        if not missing:
            continue
        row = (name, missing, len(targets))
        (undeclared if state is None else on_machine if not state else here).append(row)

    def show(title, rows, note):
        total = sum(len(m) for _, m, _ in rows)
        print(f"\n## {title}: {len(rows)} experiments, {total} cells")
        print(f"#  {note}")
        for name, missing, of in rows:
            print(f"#  {name}: {len(missing)}/{of} missing")
        return rows

    show("RUN ON THE MEASUREMENT MACHINE", on_machine,
         "machine_invariant=false -- the number is only valid from that machine")
    show("RUN ANYWHERE", here,
         "machine_invariant=true -- a laptop run of these is as good")
    show("UNDECLARED", undeclared,
         "the class never says; treat as machine-dependent until it does")

    # Everything missing runs on the measurement machine. The classification
    # above is still printed, because it says which numbers would have survived
    # a laptop run -- but it no longer decides where the run happens, and a
    # number measured on the machine is valid under either classification.
    every = on_machine + undeclared + here
    if every:
        with_data = [(n, m) for n, m, _ in every if n not in SELF_CONTAINED]
        print("\n# --- commands, all on the measurement machine ---")
        for name, missing in with_data:
            print(f'IUOO_EXPERIMENTS="{name}" '
                  f'IUOO_DATABASES="{" ".join(sorted(missing))}" '
                  f'bash run_all_experiments.sh')
        alone = [n for n, _, _ in every if n in SELF_CONTAINED]
        if alone:
            # These build their own inputs and ignore the dataset argument, so
            # one database name is passed only to keep the suite loop to a
            # single iteration. Eight would be eight identical runs, seven of
            # which the duplicate guard rejects -- noise in the failure count.
            print(f'IUOO_EXPERIMENTS="{" ".join(sorted(alone))}" '
                  f'IUOO_DATABASES="{CORE_DATABASES[0]}" '
                  f'bash run_all_experiments.sh')

    return 1 if every else 0


if __name__ == "__main__":
    sys.exit(main())
