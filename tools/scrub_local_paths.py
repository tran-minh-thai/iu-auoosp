#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Replace machine home directories in artifacts and logs by the placeholder ``<home>``.

Runners used to record their input files with absolute paths, so artifacts carried the
home directory of whichever machine wrote them: ``/Users/<name>`` on macOS,
``C:\\Users\\<name>`` on Windows (also JSON-escaped, ``C:\\\\Users\\\\<name>``), and
``/home/<name>`` on Linux. The relative part after the home directory is kept, because it
is what tells a reader which file was read. The patterns match any user name, so no user
name is written into this file.

    python3 tools/scrub_local_paths.py --check FILE...      # exit 1 if any file has a match
    python3 tools/scrub_local_paths.py --in-place FILE...   # rewrite, print the count per file
    python3 tools/scrub_local_paths.py --self-test

Files containing a NUL byte are treated as binary and left untouched.
"""
import argparse
import re
import sys

PLACEHOLDER = b"<home>"
# Order matters only for readability: the three forms cannot overlap.
PATTERNS = [
    # Windows, JSON-escaped (two backslashes), single backslash, or forward slash.
    re.compile(rb"[A-Za-z]:(?:\\\\|\\|/)Users(?:\\\\|\\|/)[^\\/\"'\s,;:<>|*?]+"),
    # Literals split in two so that this file does not match its own patterns.
    re.compile(rb"/Us" rb"ers/[^/\"'\s,;:<>|*?]+"),
    re.compile(rb"/ho" rb"me/[^/\"'\s,;:<>|*?]+"),
]


def scrub(data):
    """(new bytes, number of replacements). Binary data is returned unchanged with 0."""
    if b"\x00" in data:
        return data, 0
    total = 0
    for pattern in PATTERNS:
        data, n = pattern.subn(PLACEHOLDER, data)
        total += n
    return data, total


def self_test():
    # The paths are assembled from pieces so that this file itself carries none.
    u = b"/Us" + b"ers/"
    w = b"C:" + b"\\" + b"Us" + b"ers" + b"\\"
    cases = [
        (b'"sequence_file": "' + u + b'someone/My Drive/x/a.seq"', b'"sequence_file": "<home>/My Drive/x/a.seq"', 1),
        (b'"f": "' + w.replace(b"\\", b"\\\\") + b'MSI\\\\work\\\\a.seq"', b'"f": "<home>\\\\work\\\\a.seq"', 1),
        (b"raw=" + w + b"MSI\\work\\raw.csv", b"raw=<home>\\work\\raw.csv", 1),
        (b"C:" + u + b"MSI/a and /ho" + b"me/ci/b", b"<home>/a and <home>/b", 2),
        (b"no path here, /usr/local/bin and C:\\iuno\\x", b"no path here, /usr/local/bin and C:\\iuno\\x", 0),
        (b"binary \x00 " + u + b"someone/x", b"binary \x00 " + u + b"someone/x", 0),
    ]
    bad = 0
    for given, expected, count in cases:
        got, n = scrub(given)
        ok = got == expected and n == count
        bad += not ok
        print(f"  {'ok  ' if ok else 'FAIL'}  {given[:50]!r} -> {got[:50]!r} ({n})")
    print(f"self-test: {len(cases) - bad}/{len(cases)} cases pass")
    return 1 if bad else 0


def main(argv):
    ps = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    mode = ps.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--in-place", action="store_true")
    mode.add_argument("--self-test", action="store_true")
    ps.add_argument("files", nargs="*")
    a = ps.parse_args(argv[1:])
    if a.self_test:
        return self_test()
    if not a.files:
        ps.error("no files given")
    found = 0
    for path in a.files:
        with open(path, "rb") as fh:
            data = fh.read()
        new, n = scrub(data)
        if n:
            found += 1
            print(f"  {path}: {n} home director{'y' if n == 1 else 'ies'}"
                  + (" replaced" if a.in_place else ""))
            if a.in_place:
                with open(path, "wb") as fh:
                    fh.write(new)
    print(f"{found} of {len(a.files)} files {'rewritten' if a.in_place else 'carry a home directory'}")
    return 1 if (a.check and found) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
