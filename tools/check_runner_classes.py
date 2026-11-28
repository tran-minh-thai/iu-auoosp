#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Every `runner:` in the scenario registry must name something that exists.

This exists because the registry spent the whole rename from the old project
name carrying `iuaunosp.cli.RunX` while the package on disk was `iuauoosp`.
Nothing noticed. The registry is not decoration: run_scenario.sh reads the
`runner:` field and hands it straight to `java`, so every one of those lines was
a ClassNotFoundException waiting for whoever ran it or copied it out.

A registry entry can name three kinds of thing, and each is resolved the way the
caller would resolve it:

  * a Java class -- `iuauoosp.cli.RunGate` must exist as a source file at the
    path its package implies, AND declare that package. A file sitting at the
    right path under the wrong `package` line fails at run time exactly like a
    missing file, so both are checked.
  * a script path -- `scenarios/measure_soundness.py` must exist relative to
    the repository root.
  * the literal `none` -- the scenario has no Java runner. run_scenario.sh then
    prints the `where:` field instead of running anything, so an entry that says
    `none` without saying where is a dead end and is reported as one.

The registry is parsed the same blunt way run_scenario.sh parses it: find the
`SC<n>:` line, take the first `runner:` after it, stop at the next scenario.
Parsing it any more cleverly would mean checking a different object from the one
that actually runs.

Counts are printed with their denominators. "0 unresolved" over 0 entries parsed
is an unrun check, not a passing one, and it fails on that basis.

The reverse direction is reported but does not fail: a runner class that no
scenario names is usually a runner written before it earned a scenario number.
It misleads nobody, whereas a registry entry pointing at nothing does.

Usage:
    python3 scenarios/check_runner_classes.py            # exit 0 when clean
    python3 scenarios/check_runner_classes.py --inject-fault

--inject-fault adds three entries that cannot resolve -- a class in a package
that does not exist, a missing script, and a `none` with no `where:` -- and then
reports whether each was caught. A checker that has never caught anything has
demonstrated nothing, so the injected run is the evidence that this one bites:

    exit 1  every injected fault was reported: the check is rebuttable
    exit 2  an injected fault was NOT reported: the check is a rubber stamp
"""

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REGISTRY = ROOT / "scenarios" / "scenarios.yaml"
JAVA_SOURCE_ROOT = ROOT / "core" / "src" / "main" / "java"
RUNNER_PACKAGE_DIR = JAVA_SOURCE_ROOT / "iuauoosp" / "cli"

SCENARIO_HEADING = re.compile(r"^  (SC\d+):\s*$")
PACKAGE_DECLARATION = re.compile(r"^\s*package\s+([\w.]+)\s*;")


class Entry:
    """One scenario, with the fields this check needs and where they came from."""

    def __init__(self, name, line_number):
        self.name = name
        self.line_number = line_number
        self.runner = None
        self.runner_line = None
        self.where = None
        self.injected = False


def parse_registry(text):
    """Scenario entries, read the way run_scenario.sh reads them.

    Comment lines are dropped before anything is matched. This file documents its
    own conventions in prose that quotes the field names it is describing, and a
    scanner that does not separate the two would read a sentence about `runner:`
    as a `runner:` field.
    """
    entries = []
    current = None
    for number, raw in enumerate(text.splitlines(), start=1):
        if raw.lstrip().startswith("#"):
            continue
        heading = SCENARIO_HEADING.match(raw)
        if heading:
            current = Entry(heading.group(1), number)
            entries.append(current)
            continue
        if current is None:
            continue
        stripped = raw.strip()
        if stripped.startswith("runner:") and current.runner is None:
            current.runner = stripped[len("runner:"):].strip()
            current.runner_line = number
        elif stripped.startswith("where:") and current.where is None:
            current.where = stripped[len("where:"):].strip()
    return entries


def looks_like_a_path(runner):
    return "/" in runner or runner.endswith((".py", ".sh"))


def resolve_java_class(fqcn):
    """None when the class resolves; otherwise why it does not."""
    source = JAVA_SOURCE_ROOT.joinpath(*fqcn.split(".")).with_suffix(".java")
    if not source.is_file():
        return f"no source file at {source.relative_to(ROOT)}"
    declared = None
    for line in source.read_text(encoding="utf-8").splitlines():
        match = PACKAGE_DECLARATION.match(line)
        if match:
            declared = match.group(1)
            break
    expected = fqcn.rsplit(".", 1)[0]
    if declared != expected:
        return (f"{source.relative_to(ROOT)} declares package {declared!r}, "
                f"but the registry names package {expected!r}")
    return None


def resolve_script(path):
    return None if (ROOT / path).is_file() else f"no file at {path}"


FAULTS = [
    ("SC9001", "iuaunosp.cli.RunGate"),      # the package this check was written for
    ("SC9002", "scenarios/does_not_exist.py"),
    ("SC9003", "none"),                      # deliberately with no where:
]


def inject(entries):
    injected = []
    for name, runner in FAULTS:
        entry = Entry(name, -1)
        entry.runner = runner
        entry.injected = True
        entries.append(entry)
        injected.append(entry)
    return injected


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inject-fault", action="store_true",
                        help="add three unresolvable entries and report whether "
                             "each was caught")
    options = parser.parse_args(argv[1:])

    if not REGISTRY.is_file():
        print(f"FAIL: no registry at {REGISTRY}", file=sys.stderr)
        return 1

    entries = parse_registry(REGISTRY.read_text(encoding="utf-8"))
    injected = inject(entries) if options.inject_fault else []

    with_runner = [e for e in entries if e.runner]
    java = [e for e in with_runner if e.runner != "none" and not looks_like_a_path(e.runner)]
    scripts = [e for e in with_runner if e.runner != "none" and looks_like_a_path(e.runner)]
    declared_none = [e for e in with_runner if e.runner == "none"]

    problems = []
    for entry in java:
        why = resolve_java_class(entry.runner)
        if why:
            problems.append((entry, why))
    for entry in scripts:
        why = resolve_script(entry.runner)
        if why:
            problems.append((entry, why))
    for entry in declared_none:
        if not entry.where:
            problems.append((entry, "runner: none without a where: field, so the "
                                    "registry does not say where this scenario lives"))

    named = {e.runner.rsplit(".", 1)[-1] for e in java}
    on_disk = sorted(p.stem for p in RUNNER_PACKAGE_DIR.glob("Run*.java"))
    unregistered = [name for name in on_disk if name not in named]

    print(f"registry: {REGISTRY.relative_to(ROOT)}")
    print(f"scenario entries parsed        : {len(entries)}")
    print(f"  with a runner: field         : {len(with_runner)}")
    print(f"    java classes               : {len(java)}  "
          f"(unresolved {sum(1 for e, _ in problems if e in java)})")
    print(f"    script paths               : {len(scripts)}  "
          f"(unresolved {sum(1 for e, _ in problems if e in scripts)})")
    print(f"    declared none              : {len(declared_none)}  "
          f"(without where: {sum(1 for e in declared_none if not e.where)})")
    print(f"  without a runner: field      : {len(entries) - len(with_runner)}  "
          f"(design-only or a measurement round; run_scenario.sh refuses them)")
    print(f"runner sources in {RUNNER_PACKAGE_DIR.relative_to(ROOT)} : {len(on_disk)}  "
          f"(named by no scenario: {len(unregistered)}, reported not failed)")

    for entry, why in problems:
        origin = "INJECTED" if entry.injected else f"line {entry.runner_line}"
        print(f"    UNRESOLVED {entry.name} ({origin}): "
              f"runner: {entry.runner} -- {why}")
    if unregistered:
        print(f"    not named by any scenario: {', '.join(unregistered)}")

    if not entries:
        print("FAIL: no scenario entries parsed, so this check verified nothing",
              file=sys.stderr)
        return 1

    if options.inject_fault:
        caught = {entry for entry, _ in problems}
        missed = [e for e in injected if e not in caught]
        if missed:
            print(f"RUBBER STAMP: {len(missed)} of {len(injected)} injected faults "
                  f"were not reported: {', '.join(e.name for e in missed)}",
                  file=sys.stderr)
            return 2
        print(f"REBUTTABLE: all {len(injected)} injected faults were reported, "
              f"and the run fails on them as it must")
        return 1

    if problems:
        print(f"FAIL: {len(problems)} of {len(with_runner)} runner fields do not "
              f"resolve", file=sys.stderr)
        return 1
    print(f"PASS: all {len(with_runner)} runner fields resolve")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
