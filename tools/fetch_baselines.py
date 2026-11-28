# SPDX-License-Identifier: MIT
"""Fetch the external baseline implementations and their databases.

The sources live in the authors' own repository, ``wuc567/Pattern-Mining``.
They are downloaded into a working directory that is **not** part of this
repository and is git-ignored.

Why not vendor them. The upstream repository carries no licence file, so it
grants no redistribution rights; copying the code or the bundled paper PDFs into
this repository and publishing it would redistribute third-party material
without permission. Each published run instead pins the exact bytes it used with
a checksum manifest, which is what reproducibility actually needs.

Verified facts about the upstream layout, read from the repository rather than
recalled, on 2026-08-07:

* ``HANP-Miner/Python/HANP_Miner.py`` — parameters are set in ``__main__``, not
  taken from the command line, so a driver is generated rather than arguments
  passed. Input is one raw character sequence per line (DNA-like). Results and
  statistics are written to a result file.
* ``HANP-Miner/DataSet`` — COV, DNA1-3, SARA, SARS2, SARS2O, VIRUS1-3, baby.
* ``HUP-Miner/Algorithms/HUP-Miner.py`` — invoked as
  ``HUP-Miner.py <sequenceFile> <minau> [...]``. The utility file path is derived
  from the sequence file path as ``<dir>/utility/<name>_utility.txt``, so the
  directory layout is part of the interface.
* ``HUP-Miner/Databases`` — SDB1..SDB14 with matching ``*_utility.txt``.
* ``HUP-Miner/Algorithms/Utility.py`` — the authors assign one utility per item
  with ``random.randint(1, 10)``. Comparisons on their databases should use their
  utility files rather than regenerating values on a different scale.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import urllib.request
from pathlib import Path

RAW = "https://raw.githubusercontent.com/wuc567/Pattern-Mining/master"
API = "https://api.github.com/repos/wuc567/Pattern-Mining/contents"

# Only what the experiments actually invoke. Paper PDFs are deliberately excluded:
# they are the publishers' copyrighted material and have no place in a working tree.
WANTED = {
    "hanp": ["HANP-Miner/Python", "HANP-Miner/DataSet"],
    "haop": ["HAOP-Miner/Python", "HAOP-Miner/dataset"],
    "hup": ["HUP-Miner/Algorithms", "HUP-Miner/Databases"],
    "nosep": ["NOSEP"],
}

SKIP_SUFFIXES = (".pdf", ".rar")
SKIP_DIRS = {".idea", "__pycache__"}


def _get_json(url: str):
    with urllib.request.urlopen(url, timeout=60) as response:
        return json.load(response)


def _download(path: str, destination: Path) -> int:
    destination.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(f"{RAW}/{path}", timeout=120) as response:
        data = response.read()
    destination.write_bytes(data)
    return len(data)


def fetch_tree(remote_dir: str, root: Path) -> list[Path]:
    written: list[Path] = []
    for entry in _get_json(f"{API}/{remote_dir}"):
        name = entry["name"]
        if entry["type"] == "dir":
            if name in SKIP_DIRS:
                continue
            written.extend(fetch_tree(f"{remote_dir}/{name}", root))
            continue
        if name.lower().endswith(SKIP_SUFFIXES):
            continue
        target = root / remote_dir / name
        _download(f"{remote_dir}/{name}", target)
        written.append(target)
    return written


def write_manifest(files: list[Path], root: Path) -> Path:
    lines = []
    for path in sorted(files):
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        lines.append(f"{digest}  {path.relative_to(root).as_posix()}")
    manifest = root / "manifest.sha256"
    manifest.write_text("\n".join(lines) + "\n")
    return manifest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("external"),
                        help="working directory for third-party code; keep it git-ignored")
    parser.add_argument("--only", nargs="*", choices=sorted(WANTED),
                        help="fetch a subset; default is everything")
    args = parser.parse_args()

    root: Path = args.out
    root.mkdir(parents=True, exist_ok=True)

    selected = args.only or sorted(WANTED)
    written: list[Path] = []
    for name in selected:
        for remote_dir in WANTED[name]:
            print(f"fetching {remote_dir} ...")
            written.extend(fetch_tree(remote_dir, root))

    manifest = write_manifest(written, root)
    print(f"{len(written)} files under {root}")
    print(f"manifest: {manifest}")
    print("Third-party code, no licence upstream: do not commit it, do not republish it.")


if __name__ == "__main__":
    main()
