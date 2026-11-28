# SPDX-License-Identifier: MIT
"""The dataset identity recorded as dataset_sha256, for readers.

The runners compute it with tools/dataset_digest.sh; this is the same scheme in
Python, so a reader can recompute the identity of data it has on disk and so the
test can check the two against each other. See the shell file for why the
scheme exists.

    python3 tools/dataset_digest.py <name>.seq <name>.util     # prints c2:...
    python3 tools/dataset_digest.py --c1-forms <seq> <util>    # the four c1 values

c2:  first 16 hex of sha256( hex(sha256(seq')) "\\n" hex(sha256(util')) "\\n" ),
     seq' and util' being the bytes with every carriage return removed.
"""

import hashlib
import sys

SCHEMES = ("c2:", "c1:")


def scheme_of(value):
    """'c2', 'c1', or 'legacy' for a bare hex value written before c1."""
    value = str(value or "")
    for prefix in SCHEMES:
        if value.startswith(prefix):
            return prefix[:-1]
    return "legacy"


def _hex(data):
    return hashlib.sha256(data).hexdigest()


def digest_c2_bytes(seq, util):
    inner = "%s\n%s\n" % (_hex(seq.replace(b"\r", b"")), _hex(util.replace(b"\r", b"")))
    return "c2:" + _hex(inner.encode("ascii"))[:16]


def digest_c2(seq_path, util_path):
    with open(seq_path, "rb") as a, open(util_path, "rb") as b:
        return digest_c2_bytes(a.read(), b.read())


def c1_forms_bytes(seq, util):
    """Every c1 value the same data could have been recorded under.

    c1 hashed the raw bytes and the tool's whole output line, so it varied with
    the line endings on disk and with the tool's binary-mode marker. Returned as
    {(line_endings, marker): value} so an old value can be matched to its data.
    """
    lf = seq.replace(b"\r\n", b"\n"), util.replace(b"\r\n", b"\n")
    crlf = tuple(x.replace(b"\n", b"\r\n") for x in lf)
    forms = {}
    for endings, (s, u) in (("LF", lf), ("CRLF", crlf)):
        for marker in ("  -", " *-"):
            lines = "%s%s\n%s%s\n" % (_hex(s), marker, _hex(u), marker)
            forms[(endings, marker)] = "c1:" + _hex(lines.encode("ascii"))[:16]
    return forms


def main(argv):
    if len(argv) == 4 and argv[1] == "--c1-forms":
        with open(argv[2], "rb") as a, open(argv[3], "rb") as b:
            forms = c1_forms_bytes(a.read(), b.read())
        for (endings, marker), value in sorted(forms.items()):
            print("%-4s %-4r %s" % (endings, marker, value))
        return 0
    if len(argv) == 3:
        print(digest_c2(argv[1], argv[2]))
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
