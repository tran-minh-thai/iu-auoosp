#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Generate the documentation tables that list experiments, scenarios, defaults, constants and data.

The tables live in README.md (experiments), docs/REFERENCE.md (scenarios, constants, runner
flags) and datasets/README.md (dataset trees).

    python3 tools/readme_tables.py              # rewrite the generated sections
    python3 tools/readme_tables.py --check      # exit 1 if a file disagrees with the source
    python3 tools/readme_tables.py --self-test  # inject faults and require each to be caught

WHY GENERATED. A default typed into a README is right on the day it is typed and
wrong from the first change to the code, and nothing reports the drift: the README
still reads fluently, the number still looks plausible. So every value in these
sections is read from the file that decides it -- run.sh for the experiment list,
the scenario registry for the scenarios, the Java runners for their command-line
defaults, and the named constants for the rest -- and --check fails when the
README no longer says what those files say.

WHAT IT ALSO CHECKS. The hand-written layout table in README.md must mention every
top-level entry of the repository. A directory added without a line in that table
is exactly the thing a reader of the repository cannot find.

A generated section sits between two markers,
    <!-- generated:NAME:begin -->  ...  <!-- generated:NAME:end -->
and everything between them is replaced. The layout table sits between
    <!-- layout:begin -->  ...  <!-- layout:end -->
and is only read.
"""
from __future__ import annotations

import argparse
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA_CLI = Path("core/src/main/java/iuauoosp/cli")
JAVA_MAIN = Path("core/src/main/java")

# Flags run.sh fills in itself when it is given a dataset name.
SUPPLIED_BY_RUN_SH = {"sequences", "utilities", "dataset", "out"}

# Defaults that are expressions rather than values, said in words. An expression
# not listed here is printed as it stands in the source, never guessed at.
EXPRESSION_MEANING = {
    "sequenceFile.getFileName().toString()": "file name of --sequences",
    "Path.of(base).getFileName().toString()": "file name of --sequences, without .seq",
    "span": "the span of the cell being run",
}

# Constants that change what a run reports, beyond the command-line flags. The
# value is read from the source; only the meaning is written here.
JAVA_CONSTANTS = [
    ("core/src/main/java/iuauoosp/instrument/TimingProtocol.java", "BETWEEN_INVOCATION_FLOOR",
     "relative difference below which two timings are BELOW_RESOLUTION"),
    ("core/src/main/java/iuauoosp/select/WmnosWindowDP.java", "DEFAULT_MAX_TRACKED_POSITIONS",
     "the exact window dynamic program refuses to allocate more than 2^value states"),
    ("core/src/main/java/iuauoosp/select/ExactSelectionPolicy.java", "ATTAINABLE_FLOOR_PERCENT",
     "no loss tolerance (%) below this was attainable by greedy selection; the adaptive selector "
     "then takes the exact route"),
    ("core/src/main/java/iuauoosp/probe/RegimeProbes.java", "DEFAULT_PAIR_COUNT_LIMIT",
     "largest occurrence count for which a regime probe counts conflicting pairs; larger "
     "instances are skipped and counted"),
    ("core/src/main/java/iuauoosp/baseline/NettreePythonAdapter.java", "MAX_REPRESENTABLE_GAP",
     "largest gap bound the NetTree adapter hands to the Python baselines; a larger one is refused"),
]


# --------------------------------------------------------------------------
# Readers
# --------------------------------------------------------------------------

def read(root: Path, relative: str | Path) -> str:
    return (root / relative).read_text(encoding="utf-8")


def experiments(root: Path) -> list[tuple[str, str, str]]:
    """(name, class, what it answers) from the EXPERIMENTS block of run.sh."""
    text = read(root, "run.sh")
    block = re.search(r'^EXPERIMENTS="\n(.*?)^"', text, re.S | re.M)
    if not block:
        raise SystemExit("REFUSED: run.sh has no EXPERIMENTS block")
    rows = []
    for line in block.group(1).splitlines():
        parts = line.split(None, 2)
        if len(parts) == 3:
            rows.append((parts[0], parts[1], parts[2].strip()))
    if not rows:
        raise SystemExit("REFUSED: the EXPERIMENTS block of run.sh lists nothing")
    return rows


def dataset_free(root: Path) -> set[str]:
    """Experiments that run.sh starts without a dataset."""
    text = read(root, "run.sh")
    line = next((ln for ln in text.splitlines()
                 if ln.lstrip().startswith("if") and '"${EXPERIMENT}" = "' in ln), "")
    found = set(re.findall(r'"\$\{EXPERIMENT\}" = "([a-z-]+)"', line))
    if not found:
        raise SystemExit("REFUSED: run.sh no longer names the experiments that take no dataset")
    return found


def scenarios(root: Path) -> list[tuple[str, str]]:
    """(key, runner) from the scenario registry, in file order."""
    rows, key = [], None
    for line in read(root, "scenarios/scenarios.yaml").splitlines():
        top = re.match(r"^  ([A-Za-z0-9][A-Za-z0-9._-]*):\s*$", line)
        if top:
            key = top.group(1)
            rows.append([key, ""])
            continue
        runner = re.match(r"^    runner:\s*(.+?)\s*$", line)
        if runner and key and rows and rows[-1][0] == key:
            rows[-1][1] = runner.group(1)
    return [(k, r) for k, r in rows]


def _call_arguments(text: str, start: int) -> tuple[list[str], int]:
    """Split the argument list of a call whose '(' is at text[start]."""
    depth, i, current, parts, quote = 0, start, "", [], None
    while i < len(text):
        c = text[i]
        if quote:
            current += c
            if c == "\\":
                current += text[i + 1]
                i += 1
            elif c == quote:
                quote = None
        elif c in "\"'":
            quote = c
            current += c
        elif c == "(":
            depth += 1
            if depth > 1:
                current += c
        elif c == ")":
            depth -= 1
            if depth == 0:
                parts.append(current.strip())
                return parts, i
            current += c
        elif c == "," and depth == 1:
            parts.append(current.strip())
            current = ""
        else:
            current += c
        i += 1
    raise SystemExit("REFUSED: unbalanced call in a runner source")


def java_constants(root: Path) -> dict[str, str]:
    """NAME -> literal for every numeric or string static final in the main source."""
    found: dict[str, str] = {}
    for path in (root / JAVA_MAIN).rglob("*.java"):
        for m in re.finditer(r"static final [\w<>\[\]]+ ([A-Z][A-Z0-9_]*)\s*=\s*([^;]+);",
                             path.read_text(encoding="utf-8")):
            found.setdefault(m.group(1), m.group(2).strip())
    return found


def runner_flags(root: Path, class_name: str, constants: dict[str, str]) -> list[tuple[str, str]]:
    """(flag, default) for every flag a runner reads, in the order first read."""
    text = read(root, JAVA_CLI / f"{class_name}.java")
    flags: dict[str, list[str]] = {}
    for m in re.finditer(r"\.(getInt|get|require|flag)\(", text):
        args, _ = _call_arguments(text, m.end() - 1)
        if not args or not re.fullmatch(r'"[a-z0-9-]+"', args[0]):
            continue
        method, name = m.group(1), args[0].strip('"')
        if method == "get" and len(args) != 2:
            continue                       # a Map lookup, not the argument parser
        if method == "require":
            value = "required"
        elif method == "flag":
            value = "switch, off unless given"
        else:
            expr = args[1]
            ident = re.fullmatch(r"(?:[\w.]+\.)?([A-Z][A-Z0-9_]*)", expr)
            if ident and ident.group(1) in constants:
                expr = constants[ident.group(1)]
            value = EXPRESSION_MEANING.get(expr, expr)
        seen = flags.setdefault(name, [])
        if value not in seen:
            seen.append(value)
    return [(name, " / ".join(values)) for name, values in flags.items()]


def shell_constants(root: Path) -> list[tuple[str, str, str]]:
    run_sh = read(root, "run.sh")
    heaps = sorted(set(re.findall(r"java\s+(-Xmx\w+)", run_sh)))
    if len(heaps) != 1:
        raise SystemExit(f"REFUSED: run.sh starts java with {len(heaps)} different heap limits: {heaps}")
    suite = read(root, "run_all_experiments.sh")
    reps = re.search(r"IUOO_REPETITIONS:-(\d+)", suite)
    if not reps:
        raise SystemExit("REFUSED: run_all_experiments.sh sets no default repetition count")
    return [
        ("run.sh", heaps[0], "heap limit of every JVM that run.sh starts"),
        ("run_all_experiments.sh", f"IUOO_REPETITIONS={reps.group(1)}",
         "timed repetitions per configuration in a suite run, unless overridden"),
    ]


def repetition_tiers(root: Path) -> str:
    """The tiered repetition rule, read from TimingProtocol.repetitionsFor."""
    text = read(root, "core/src/main/java/iuauoosp/instrument/TimingProtocol.java")
    body = re.search(r"int repetitionsFor\(double observedSeconds\)\s*\{(.*?)\n    \}", text, re.S)
    if not body:
        raise SystemExit("REFUSED: TimingProtocol.repetitionsFor not found")
    steps = re.findall(r"observedSeconds\s*(<=?)\s*(\d+)\)\s*\{\s*return (\d+);", body.group(1))
    last = re.findall(r"return (\d+);\s*$", body.group(1).strip())
    if not steps or not last:
        raise SystemExit("REFUSED: the shape of TimingProtocol.repetitionsFor changed; update this reader")
    parts = [f"{'under' if op == '<' else 'up to'} {limit} s: {n}" for op, limit, n in steps]
    parts.append(f"longer: {last[-1]}")
    return "; ".join(parts)


def separation_multiplier(root: Path) -> str:
    text = read(root, "core/src/main/java/iuauoosp/instrument/TimingProtocol.java")
    m = re.search(r"difference > (\d+(?:\.\d+)?) \* se", text)
    if not m:
        raise SystemExit("REFUSED: the separation rule in TimingProtocol changed; update this reader")
    return m.group(1)


# --------------------------------------------------------------------------
# Rendering
# --------------------------------------------------------------------------

def render_experiments(root: Path) -> str:
    free = dataset_free(root)
    lines = ["| experiment | runner class | what it answers | command |", "|---|---|---|---|"]
    for name, cls, what in experiments(root):
        required = [f for f, v in runner_flags(root, cls, {}) if v == "required"
                    and f not in SUPPLIED_BY_RUN_SH]
        extra = "".join(f" --{f} <{f}>" for f in required)
        target = "" if name in free else " <dataset>"
        lines.append(f"| `{name}` | `{cls}` | {what} | `bash run.sh {name}{target}{extra}` |")
    return "\n".join(lines)


def render_scenarios(root: Path) -> str:
    by_class = {cls: name for name, cls, _ in experiments(root)}
    free = dataset_free(root)
    lines = ["| scenario | runner | how to run it |", "|---|---|---|"]
    for key, runner in scenarios(root):
        cls = runner.rsplit(".", 1)[-1] if runner.startswith("iuauoosp.cli.") else ""
        if cls and cls in by_class:
            name = by_class[cls]
            how = f"`bash run.sh {name}{'' if name in free else ' <dataset>'}`"
        elif cls and (root / JAVA_CLI / f"{cls}.java").exists():
            required = [f for f, v in runner_flags(root, cls, {}) if v == "required"]
            args = "".join(f" --{f} <{f}>" for f in required)
            how = f"`java -Xmx8g -cp core/target/classes {runner}{args}`"
        elif runner.startswith("tools/") and (root / runner.split()[0]).exists():
            how = f"`python3 {runner}`"
        elif runner in ("", "none"):
            how = "not runnable here: a record of runs, see its entry in the registry"
        else:
            how = f"runner `{runner}` is not in this repository"
        lines.append(f"| `{key}` | `{runner or 'none'}` | {how} |")
    return "\n".join(lines)


def render_defaults(root: Path) -> str:
    constants = java_constants(root)
    classes = sorted(p.stem for p in (root / JAVA_CLI).glob("Run*.java"))
    by_class = {cls: name for name, cls, _ in experiments(root)}
    out = []
    for cls in classes:
        flags = runner_flags(root, cls, constants)
        title = f"`{by_class[cls]}` ({cls})" if cls in by_class else f"{cls} (run with java directly)"
        out += ["<details>", f"<summary>{title}: {len(flags)} flags</summary>", "",
                "| flag | default |", "|---|---|"]
        out += [f"| `--{f}` | `{v}` |" for f, v in flags]
        out += ["", "</details>", ""]
    return "\n".join(out).rstrip("\n")


def render_constants(root: Path) -> str:
    lines = ["| where | value | what it decides |", "|---|---|---|"]
    for where, value, what in shell_constants(root):
        lines.append(f"| `{where}` | `{value}` | {what} |")
    for path, name, what in JAVA_CONSTANTS:
        text = read(root, path)
        m = re.search(rf"static final [\w<>\[\]]+ {name}\s*=\s*([^;]+);", text)
        if not m:
            raise SystemExit(f"REFUSED: {name} not found in {path}")
        lines.append(f"| `{Path(path).stem}.{name}` | `{m.group(1).strip()}` | {what} |")
    lines.append(f"| `TimingProtocol.repetitionsFor` | {repetition_tiers(root)} | timed repetitions "
                 f"chosen from the last warm-up, when no count is given |")
    lines.append(f"| `TimingProtocol` separation | {separation_multiplier(root)} standard errors | "
                 f"a difference must exceed this and the floor above to be SEPARATED |")
    return "\n".join(lines)


# What each dataset tree is. The numbers beside it are measured; this sentence is
# not, and a tree with no sentence here is refused rather than listed blank.
TREE_MEANING = {
    "nettree": "genome databases with measured quantity",
    "tierD": "generated probe families",
    "tierB": "transaction databases converted from SPMF",
    "uci": "Online Retail with recovered quantities",
    "coverage": "raw depth tracks and the scripts that build genome sets from them",
    "maue": "checksums and build script only; fetch_upstream.sh downloads the MAUE-Miner data",
}


def tracked_files(root: Path, prefix: str) -> list[str]:
    try:
        listed = subprocess.run(["git", "ls-files", "-z", "--", prefix], cwd=root, capture_output=True,
                                check=True).stdout.decode().split("\0")
        return [p for p in listed if p]
    except (subprocess.CalledProcessError, FileNotFoundError):
        base = root / prefix
        return [str(p.relative_to(root)) for p in base.rglob("*") if p.is_file()] if base.exists() else []


def render_trees(root: Path) -> str:
    files = tracked_files(root, "datasets")
    trees = sorted({f.split("/")[1] for f in files if f.count("/") >= 2})
    unknown = [t for t in trees if t not in TREE_MEANING]
    if unknown:
        raise SystemExit(f"REFUSED: dataset trees with no description in TREE_MEANING: {unknown}")
    lines = ["| tree | databases | files | manifest entries | size | what it is |",
             "|---|---|---|---|---|---|"]
    for tree in trees:
        inside = [f for f in files if f.startswith(f"datasets/{tree}/")]
        databases = sum(1 for f in inside if f.endswith(".seq"))
        size = sum((root / f).stat().st_size for f in inside)
        entries = 0
        for f in inside:
            if Path(f).name == "manifest.sha256":
                entries += sum(1 for ln in read(root, f).splitlines() if ln.strip() and not ln.startswith("#"))
        lines.append(f"| `{tree}/` | {databases} | {len(inside)} | {entries} | {size / 1e6:.1f} MB | "
                     f"{TREE_MEANING[tree]} |")
    top = [f for f in files if f.count("/") == 1 and f.endswith(".seq")]
    tag = re.search(r'TAG="\$\{1:-([^}]+)\}"', read(root, "datasets/pull.sh"))
    if not tag:
        raise SystemExit("REFUSED: datasets/pull.sh names no default release tag")
    lines.append(f"| this directory | {len(top)} | {2 * len(top)} | -- | -- | committed databases whitelisted by "
                 f"name, plus the shared release `{tag.group(1)}` that `pull.sh` fetches and git ignores |")
    return "\n".join(lines)


TARGETS = {
    "README.md": {
        "experiments": render_experiments,
    },
    "docs/REFERENCE.md": {
        "scenarios": render_scenarios,
        "defaults": render_defaults,
        "constants": render_constants,
    },
    "datasets/README.md": {
        "trees": render_trees,
    },
}


def regenerate(root: Path, target: str, text: str) -> str:
    for name, render in TARGETS[target].items():
        # The body may be empty, as it is in a file that has never been generated.
        pattern = re.compile(rf"(<!-- generated:{name}:begin -->\n)(?:.*?\n)?(<!-- generated:{name}:end -->)", re.S)
        if len(pattern.findall(text)) != 1:
            raise SystemExit(f"REFUSED: {target} must hold exactly one generated:{name} section")
        text = pattern.sub(lambda m, body=render(root): m.group(1) + body + "\n" + m.group(2), text)
    return text


def top_level_entries(root: Path) -> list[str]:
    try:
        listed = subprocess.run(["git", "ls-files", "-z"], cwd=root, capture_output=True,
                                check=True).stdout.decode().split("\0")
        names = {p.split("/")[0] for p in listed if p}
    except (subprocess.CalledProcessError, FileNotFoundError):
        names = {p.name for p in root.iterdir()}
    return sorted(n for n in names if not n.startswith("."))


def layout_gaps(root: Path, readme: str) -> list[str]:
    table = re.search(r"<!-- layout:begin -->(.*?)<!-- layout:end -->", readme, re.S)
    if not table:
        return ["README.md has no layout table between layout markers"]
    body = table.group(1)
    return [n for n in top_level_entries(root)
            if f"`{n}`" not in body and f"`{n}/`" not in body]


def check(root: Path) -> int:
    problems = 0
    for target in TARGETS:
        text = read(root, target)
        if regenerate(root, target, text) != text:
            problems += 1
            print(f"DRIFT: {target} does not say what the source says. Run: python3 tools/readme_tables.py")
    gaps = layout_gaps(root, read(root, "README.md"))
    if gaps:
        problems += 1
        print(f"LAYOUT: {len(gaps)} top-level entries missing from the layout table: {gaps}")
    counted = len(experiments(root)), len(scenarios(root)), len(list((root / JAVA_CLI).glob("Run*.java")))
    print(f"checked: {counted[0]} experiments, {counted[1]} scenarios, {counted[2]} runners, "
          f"{len(top_level_entries(root))} top-level entries, {len(TARGETS)} files")
    return 1 if problems else 0


# --------------------------------------------------------------------------
# Self-test
# --------------------------------------------------------------------------

def self_test() -> int:
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        mirror = Path(tmp) / "repo"
        for rel in ("run.sh", "run_all_experiments.sh", "README.md", "docs/REFERENCE.md",
                    "scenarios/scenarios.yaml", "datasets/README.md", "datasets/pull.sh"):
            (mirror / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, mirror / rel)
        shutil.copytree(ROOT / JAVA_MAIN, mirror / JAVA_MAIN)
        # A small stand-in for the dataset trees: the check only needs files to count.
        (mirror / "datasets/nettree").mkdir(parents=True)
        (mirror / "datasets/nettree/a.seq").write_text("1:1\n", encoding="utf-8")
        (mirror / "datasets/nettree/manifest.sha256").write_text("x  a.seq\n", encoding="utf-8")
        for name in top_level_entries(ROOT):
            if not (mirror / name).exists():
                (mirror / name).mkdir()
        for target in TARGETS:
            (mirror / target).write_text(regenerate(mirror, target, read(mirror, target)), encoding="utf-8")

        def expect(label: str, should_fail: bool) -> None:
            nonlocal failures
            try:
                code = check(mirror)
            except SystemExit as refusal:       # a refusal is a detection too
                print(f"      refused: {refusal}")
                code = 1
            ok = (code != 0) == should_fail
            failures += 0 if ok else 1
            print(f"{'pass' if ok else 'FAIL'}  {label}")

        expect("clean mirror passes", False)

        def inject(rel: str, before: str, after: str, label: str) -> None:
            nonlocal failures
            path = mirror / rel
            text = path.read_text(encoding="utf-8")
            if text.count(before) != 1:
                failures += 1
                print(f"FAIL  injection for '{label}' did not land ({text.count(before)} matches)")
                return
            path.write_text(text.replace(before, after, 1), encoding="utf-8")
            expect(f"{label} is caught", True)
            path.write_text(text, encoding="utf-8")

        inject(str(JAVA_CLI / "RunTraversalBaseline.java"), 'getInt("cell-budget-minutes", 60)',
               'getInt("cell-budget-minutes", 90)', "a changed runner default")
        inject("run.sh", "exec java -Xmx8g -cp", "exec java -Xmx4g -cp", "one of two heap limits changed")
        run_sh = mirror / "run.sh"
        original = run_sh.read_text(encoding="utf-8")
        if original.count("-Xmx8g") < 2:
            failures += 1
            print("FAIL  injection for 'every heap limit changed' did not land")
        else:
            run_sh.write_text(original.replace("-Xmx8g", "-Xmx4g"), encoding="utf-8")
            expect("every heap limit changed is caught", True)
            run_sh.write_text(original, encoding="utf-8")
        inject("run_all_experiments.sh", "IUOO_REPETITIONS:-5", "IUOO_REPETITIONS:-3",
               "a changed suite repetition count")
        inject("core/src/main/java/iuauoosp/instrument/TimingProtocol.java",
               "BETWEEN_INVOCATION_FLOOR = 0.10", "BETWEEN_INVOCATION_FLOOR = 0.05", "a changed timing floor")
        inject("scenarios/scenarios.yaml", "  SC48:\n", "  SC49:\n    runner: none\n  SC48:\n",
               "a scenario added to the registry")
        inject("datasets/pull.sh", 'TAG="${1:-v1.2.1-measured-quantity}"', 'TAG="${1:-v9.9.9}"',
               "a changed default data release")
        (mirror / "datasets/nettree/b.seq").write_text("1:1\n", encoding="utf-8")
        expect("a database added to a tree is caught", True)
        (mirror / "datasets/nettree/b.seq").unlink()
        (mirror / "brand-new-directory").mkdir()
        expect("a top-level entry missing from the layout table is caught", True)
        (mirror / "brand-new-directory").rmdir()
        expect("clean mirror passes again after every injection is undone", False)
    print(f"\nself-test: {failures} failed")
    return 1 if failures else 0


def main(argv: list[str]) -> int:
    ps = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ps.add_argument("--check", action="store_true", help="exit 1 if README.md is stale")
    ps.add_argument("--self-test", action="store_true", help="inject faults and require each to be caught")
    options = ps.parse_args(argv[1:])
    if options.self_test:
        return self_test()
    if options.check:
        return check(ROOT)
    for target in TARGETS:
        text = read(ROOT, target)
        fresh = regenerate(ROOT, target, text)
        (ROOT / target).write_text(fresh, encoding="utf-8")
        print(f"{target}: generated sections " + ("rewritten" if fresh != text else "already current"))
    return check(ROOT)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
