# SPDX-License-Identifier: MIT
"""Detects datasets that are the same sequence under two names.

Why this exists. The dataset table listed eight Tier C datasets. Two of them, ``COV`` and
``SARS2``, turned out to carry byte-identical item sequences — the same
SARS-CoV-2 genome under two names, differing only in the quantities assigned to
it. Reporting both would have counted one piece of evidence twice, and nothing
in either file said so; it surfaced only because their occurrence counts came out
equal and that looked odd.

A note in a document would not have caught it, and will not catch the next one.
This check does, and it is cheap enough to run before any table is built.

Two datasets are reported as duplicates when their **item** sequences match. The
quantities are deliberately ignored: two different quantity assignments over one
sequence are one piece of structural evidence, not two, and that is exactly the
case that has to be caught. A pair that differs only in quantities is still
useful — it is a controlled pair — but it must be presented as one dataset with
two assignments rather than as two datasets.
"""

from __future__ import annotations

import argparse
import hashlib
import sys
from collections import defaultdict
from pathlib import Path


def item_digest(path: Path) -> tuple[str, int]:
    """Hash of the item sequence alone, plus its length in positions."""
    items: list[str] = []
    for line in path.read_text().splitlines():
        for token in line.split():
            items.append(token.split(":")[0] if ":" in token else token)
    joined = " ".join(items)
    return hashlib.sha256(joined.encode()).hexdigest(), len(items)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("roots", nargs="+", type=Path,
                        help="directories to scan for .seq files")
    parser.add_argument("--fail-on-duplicate", action="store_true",
                        help="exit non-zero when any duplicate is found")
    args = parser.parse_args(argv)

    by_digest: dict[str, list[tuple[str, int]]] = defaultdict(list)
    scanned = 0
    for root in args.roots:
        for path in sorted(Path(root).rglob("*.seq")):
            digest, length = item_digest(path)
            # The name includes the parent so tie-break variants of one dataset
            # do not read as unrelated files.
            by_digest[digest].append((f"{path.parent.name}/{path.stem}", length))
            scanned += 1

    duplicates = {d: names for d, names in by_digest.items() if len(names) > 1}
    print(f"scanned            : {scanned} .seq files")
    print(f"distinct sequences : {len(by_digest)}")
    print(f"duplicate groups   : {len(duplicates)}")
    for names in duplicates.values():
        length = names[0][1]
        print(f"   {length} positions, identical items: " + ", ".join(n for n, _ in names))

    if duplicates and args.fail_on_duplicate:
        print("\nA table built over these would count one sequence more than once. "
              "Keep one name per group, or present the group as one dataset with "
              "several quantity assignments.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
