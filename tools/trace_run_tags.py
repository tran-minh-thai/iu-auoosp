#!/usr/bin/env python3
"""Back-reference between a number in a document and the artifact that produced it.

Two jobs:
  1. CHECK: every [[run:<id>]] tag in a document must point at a directory that
     exists. A dead tag is a number nobody can trace back.
  2. REPORT: the reverse table, "artifact X is cited in these places", so that
     replacing a number shows immediately what still quotes the old one.

Why it exists: a count on 2026-08-12 found 362 numbers quoted across the
documents and exactly one carrying a run id, and 293 artifact directories of
which two were named anywhere. Without this, changing one number means grepping
for its digits, which is expensive and misses cases.

Usage in a document:
    ... decided 920/1225 pairs [[run:SC39_20260812-161630-096]] ...

Exit code is 1 when any tag is dead, so this can gate a commit.
"""
import re
import sys
from pathlib import Path
from collections import defaultdict

# The code repository and the manuscript are siblings under the project
# directory, so anchor on the project (this file's grandparent's parent) and
# take the documents from paper/. Anchoring on the parent would scan the code
# tree instead. This works from any directory one level under the repository
# root, which is where the tools live.
PROJECT = Path(__file__).resolve().parent.parent.parent
ROOT = (PROJECT / "paper" if (PROJECT / "paper").is_dir()
        else Path(__file__).resolve().parent.parent)
DOCS = sorted(p for p in ROOT.glob("*.md")) + sorted(ROOT.glob("*/*.md"))
TAG = re.compile(r"\[\[run:([A-Za-z0-9_.-]+)\]\]")

# A research document holds both citations and sentences ABOUT citations: a log
# entry describing a fault-injection test writes a tag that is meant to be read,
# not followed. Counting those reports a dead tag for something nobody cited.
# The convention that separates them is the code span: a citation is written
# bare in the prose, a mention is wrapped in backticks. Strip inline code before
# scanning, one span at a time and never across a line break, so that a tag
# sitting outside the backticks on a line that also contains code survives.
CODE_SPAN = re.compile(r"`[^`\n]*`")


def _runs_in(*paths):
    """Directory names of every run under the given roots.

    Artifacts live in two trees with DIFFERENT nesting: results/ holds run
    directories directly, while iuno-results/ groups them one level deeper, by
    the timestamp of each publishing round. Walking only one level made every
    tag pointing at a run from the measurement machine report as dead -- a false
    alarm, and the kind that stops people trusting the checker. Walk two.
    """
    found = set()
    for path in paths:
        if not path.is_dir():
            continue
        for child in path.iterdir():
            if not child.is_dir():
                continue
            found.add(child.name)
            for grandchild in child.iterdir():
                if grandchild.is_dir():
                    found.add(grandchild.name)
    return found


runs = _runs_in(PROJECT / "results",
                PROJECT / "IU-AUOOSP Code" / "iuno-results")

used = defaultdict(list)
dead = []
for doc in DOCS:
    if "results/" in str(doc.relative_to(ROOT)):
        continue
    try:
        text = doc.read_text(encoding="utf-8")
    except Exception:
        continue
    for n, line in enumerate(text.splitlines(), 1):
        for m in TAG.finditer(CODE_SPAN.sub(" ", line)):
            rid = m.group(1)
            rel = str(doc.relative_to(ROOT))
            used[rid].append(f"{rel}:{n}")
            if rid not in runs:
                dead.append((rel, n, rid))

print(f"  artifact directories found : {len(runs)}")
print(f"  [[run:...]] tags in documents: "
      f"{sum(len(v) for v in used.values())} tags, {len(used)} artifacts")
print(f"  DEAD TAGS (pointing at no artifact): {len(dead)}")
for rel, n, rid in dead:
    print(f"     {rel}:{n} -> {rid}")

if used:
    print("\n  === REVERSE TABLE: where each artifact is cited ===")
    for rid in sorted(used):
        mark = "" if rid in runs else "  [!] DOES NOT EXIST"
        print(f"    {rid}{mark}")
        for where in used[rid]:
            print(f"        {where}")

sys.exit(1 if dead else 0)
