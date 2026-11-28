# SPDX-License-Identifier: MIT
"""Turn MAUE-Miner's own datasets into this project's format, changing nothing.

Their files pair position-by-position: SDBn.txt carries one event character per
position, SDBn_NoExt.txt one utility digit per position. Both are copied through
unchanged — the point of SC35-on-their-data is that no quantity of ours enters it.

Three mapping decisions, all forced rather than chosen:

  items    — their event characters, numbered in order of first appearance; the
             charmap is written next to the data so the numbering is reversible.
  q(t)     — their digit, verbatim. Measured 1..9 with no zeros in all seven
             files, so the strictly-positive requirement holds without patching.
  u(x) = 1 — their model has NO per-item external utility; utility is entirely
             per position (their expected pattern utility: the sum over occurrences of the utility of one occurrence).
             With u = 1 this project's AU = WMNOS/m reduces to exactly their
             EAU = EPU/m, so the two measures differ in one thing only: whether
             the occurrence set is the traversal's output or a maximum.
"""
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
UPSTREAM = HERE.parents[1] / "third_party" / "maue" / "DataSets"

for name in ["SDB2", "SDB3", "SDB4", "SDB5", "SDB6", "SDB7", "SDB8"]:
    events = [l.strip() for l in (UPSTREAM / f"{name}.txt").read_text().splitlines() if l.strip()]
    digits = [l.strip() for l in (UPSTREAM / f"{name}_NoExt.txt").read_text().splitlines() if l.strip()]
    if len(events) != len(digits):
        raise SystemExit(f"{name}: {len(events)} event lines vs {len(digits)} utility lines")

    alphabet = {}
    for line in events:
        for ch in line:
            alphabet.setdefault(ch, len(alphabet) + 1)

    rows = []
    for i, (e, d) in enumerate(zip(events, digits)):
        if len(e) != len(d):
            raise SystemExit(f"{name} line {i}: {len(e)} events but {len(d)} digits")
        if any(c == '0' for c in d):
            raise SystemExit(f"{name} line {i}: a zero utility, which the model forbids")
        rows.append(' '.join(f"{alphabet[ch]}:{int(c)}" for ch, c in zip(e, d)))

    (HERE / f"{name}.seq").write_text('\n'.join(rows) + '\n')
    (HERE / f"{name}.util").write_text(
        "# item unit_profit\n"
        "# 1 for every item: their utility is per position, not per item, so any\n"
        "# other value would add a weighting their model does not have.\n"
        + ''.join(f"{v} 1\n" for v in sorted(alphabet.values())))
    (HERE / f"{name}.charmap").write_text(
        "# character item\n" + ''.join(f"{k} {v}\n" for k, v in alphabet.items()))
    (HERE / f"{name}.quantity.json").write_text(json.dumps({
        "protocol": "upstream, unchanged",
        "source": f"third_party/maue/DataSets/{name}.txt + {name}_NoExt.txt",
        "sequences": len(rows),
        "positions": sum(len(e) for e in events),
        "alphabet": len(alphabet),
        "external_utility": "1 for every item (their model has none)",
    }, indent=2) + '\n')
    print(f"{name}: {len(rows)} sequences, {sum(len(e) for e in events)} positions, "
          f"alphabet {len(alphabet)}")
