#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Build the ``baby`` databases from HANP-Miner's own file, which is not stored here.

``baby`` is the sequence file distributed with the HANP-Miner code
(``wuc567/Pattern-Mining``, ``HANP-Miner/DataSet/baby.txt``). That repository
publishes no licence, so the file is downloaded at a pinned commit, checked by its
git blob id, and converted with ``tools/datagen.py``:

* ``datasets/nettree/baby.{seq,util,charmap,quantity.json}``: item-dependent
  quantities, master seed 20260807;
* ``datasets/nettree/baby_flat.*``: the flat protocol, same seed.

The output is checked against ``datasets/nettree/baby.sha256`` (the sha256 of the
files the results were measured on), so a build that differs by one byte stops.

    python3 tools/build_baby.py                     # download, build, verify
    python3 tools/build_baby.py --source baby.txt   # use a local copy of their file
"""
import argparse
import hashlib
import os
import sys
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import datagen  # noqa: E402

COMMIT = "e39c27efc0bb3615c58160896d137f40741093f4"
URL = f"https://raw.githubusercontent.com/wuc567/Pattern-Mining/{COMMIT}/HANP-Miner/DataSet/baby.txt"
BLOB = "fa522f4f6302c8045d4a1a375c58b01c618c3c35"
SEED = 20260807
OUT = ROOT / "datasets" / "nettree"
MANIFEST = OUT / "baby.sha256"


def git_blob_id(data):
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def main(argv):
    ps = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ps.add_argument("--source", help="local copy of their baby.txt instead of downloading it")
    a = ps.parse_args(argv[1:])
    with tempfile.TemporaryDirectory() as work:
        plain = Path(work) / "baby.txt"
        if a.source:
            plain.write_bytes(Path(a.source).read_bytes())
        else:
            with urllib.request.urlopen(URL, timeout=60) as response:
                plain.write_bytes(response.read())
        blob = git_blob_id(plain.read_bytes())
        if blob != BLOB:
            raise SystemExit(f"REFUSED: baby.txt has blob id {blob}, expected {BLOB} (commit {COMMIT[:12]})")
        built = Path(work) / "out"
        datagen.assign_utilities_to_character_file(plain, built, "item-dependent", SEED)
        datagen.assign_utilities_to_character_file(plain, built, "flat", SEED, suffix="_flat")
        expected = {}
        for line in MANIFEST.read_text().splitlines():
            if line.strip() and not line.startswith("#"):
                digest, name = line.split(None, 1)
                expected[name.strip()] = digest
        produced = sorted(p.name for p in built.iterdir())
        if produced != sorted(expected):
            raise SystemExit(f"REFUSED: built {produced}, manifest lists {sorted(expected)}")
        bad = [n for n in produced
               if hashlib.sha256((built / n).read_bytes()).hexdigest() != expected[n]]
        if bad:
            raise SystemExit(f"REFUSED: {len(bad)} of {len(produced)} files differ from {MANIFEST.name}: {bad}")
        OUT.mkdir(parents=True, exist_ok=True)
        for n in produced:
            (OUT / n).write_bytes((built / n).read_bytes())
    print(f"built {len(produced)} files into {os.path.relpath(OUT, ROOT)}, all matching {MANIFEST.name}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
