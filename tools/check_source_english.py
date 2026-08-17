#!/usr/bin/env python3
"""Refuse source that is not English, or that carries paper numbering.

Published source is English-only, and it must not name a section, equation,
theorem, lemma or definition by the number the paper gives it: paper numbering
is a separate number space, so such a reference dies silently the moment the
paper is renumbered. Name the object instead.

Four signals, each of which has caught a real leftover in this repository:

  diacritics    a Vietnamese tone mark anywhere in the file.
  words         a word-boundary, case-insensitive match on common un-accented
                Vietnamese function words. Stripping the tone marks off a
                Vietnamese comment defeats the diacritic signal completely, and
                that is how three files stayed unnoticed; the words survive the
                stripping, so they are what gets looked for. The match must be
                case-insensitive: one of the three said "KHA THI" in capitals
                and no lower-case function word at all.
  paper-number  "Theorem 8", "Definition 11", "(26)" in a string literal, "§3".
                Matched over comment text with the javadoc star margin removed
                and line breaks folded to spaces, because the one real instance
                in this repository was wrapped as "the whole Theorem\\n * 8-14
                chain" and a line-at-a-time match walked straight past it.
  empty-parens  " ()" in prose: the scar left behind when a paper reference was
                deleted from inside the parentheses rather than reworded. Both
                instances found here sat next to text that was otherwise clean.

Scope is measured, not listed by name: every file git tracks whose extension is
a source or documentation extension, minus anything sitting under a directory a
run wrote. Run artifacts are recognised by the marker files a run leaves
(run_meta.json, runs.tsv, environment.md) rather than by directory name, so a
new results directory is out of scope automatically and a new runner class is in
scope automatically. Artifacts are deliberately not rewritten: they record what
a past run actually printed, including the text this check now forbids.

    python3 tools/check_source_english.py            # exits 1 on any violation
    python3 tools/check_source_english.py --self-test

The self-test injects one fault of each kind into a copy of a real file and
fails unless every one of them is caught, and unless the clean copy passes. It
also asserts that each injection actually landed, because a check that reports
"not caught" for an injection that silently failed to apply is indistinguishable
from a check that does not work.
"""

from __future__ import annotations

import re
import subprocess
import sys
import tokenize
from pathlib import Path

SOURCE_EXTENSIONS = {".java", ".py", ".sh", ".xml", ".md"}

# A directory holding any of these is a directory some run wrote into.
RUN_MARKERS = ("run_meta.json", "runs.tsv", "environment.md")

DIACRITICS = re.compile(
    "[àáâãèéêìíòóôõùúýăđĩũơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ"
    "ÀÁÂÃÈÉÊÌÍÒÓÔÕÙÚÝĂĐĨŨƠƯẠẢẤẦẨẪẬẮẰẲẴẶẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỴỶỸ]"
)

FUNCTION_WORDS = re.compile(
    r"\b(?:khong|duoc|cua|nen|voi|la|va|thi)\b", re.IGNORECASE
)

PAPER_NUMBER = re.compile(
    r"§\s*\d"
    r"|\b(?:theorem|lemma|definition|proposition|corollary|equation|section|table)"
    r"\s+\d",
    re.IGNORECASE,
)

# An equation number inside a string literal. It has to stand alone: the test
# fixtures carry SPMF itemsets such as <(7)(18)(19)(5)(4)>, and every digit in
# those is parenthesised too.
LITERAL_PAPER_NUMBER = re.compile(r"(?:^|\s)\(\d{1,2}\)(?=\s|$)")

EMPTY_PARENS = re.compile(r"(?<=\s)\(\)")


class Violation:
    def __init__(self, path: str, line: int, signal: str, text: str) -> None:
        self.path = path
        self.line = line
        self.signal = signal
        self.text = text.strip()

    def __str__(self) -> str:
        shown = self.text if len(self.text) <= 96 else self.text[:93] + "..."
        return f"{self.path}:{self.line}: [{self.signal}] {shown}"


# --------------------------------------------------------------------------
# Which files are in scope
# --------------------------------------------------------------------------


def tracked_files(root: Path) -> list[str]:
    out = subprocess.run(
        ["git", "ls-files", "-z"], cwd=root, capture_output=True, text=True, check=True
    ).stdout
    return [p for p in out.split("\0") if p]


def written_by_a_run(root: Path, relative: str) -> bool:
    directory = (root / relative).parent
    while True:
        if any((directory / marker).exists() for marker in RUN_MARKERS):
            return True
        if directory == root or directory.parent == directory:
            return False
        directory = directory.parent


def files_in_scope(root: Path) -> list[str]:
    # This file is exempt from its own check, and cannot be anything else: the
    # self-test has to contain one real instance of every fault it injects, and
    # the module docstring has to be able to quote them. The exemption is this
    # file's own identity rather than its name, so it survives a rename and
    # covers nothing else; the report prints it so that it stays visible.
    self_path = Path(__file__).resolve()
    return [
        p
        for p in tracked_files(root)
        if Path(p).suffix in SOURCE_EXTENSIONS
        and not written_by_a_run(root, p)
        and (root / p).resolve() != self_path
    ]


# --------------------------------------------------------------------------
# Prose regions: comments and string literals, per language
# --------------------------------------------------------------------------


def java_regions(text: str) -> list[tuple[int, str, str]]:
    """Return (line, kind, text) for every comment and string literal."""
    regions: list[tuple[int, str, str]] = []
    i, line, n = 0, 1, len(text)
    while i < n:
        c = text[i]
        if c == "\n":
            line += 1
            i += 1
        elif text.startswith("//", i):
            end = text.find("\n", i)
            end = n if end < 0 else end
            regions.append((line, "comment", text[i + 2 : end]))
            i = end
        elif text.startswith("/*", i):
            end = text.find("*/", i + 2)
            end = n if end < 0 else end + 2
            body = text[i:end]
            regions.append((line, "comment", body))
            line += body.count("\n")
            i = end
        elif text.startswith('"""', i):  # text block
            end = text.find('"""', i + 3)
            end = n if end < 0 else end + 3
            body = text[i:end]
            regions.append((line, "literal", body))
            line += body.count("\n")
            i = end
        elif c in "\"'":
            j = i + 1
            while j < n and text[j] != c:
                j += 2 if text[j] == "\\" else 1
            regions.append((line, "literal", text[i + 1 : j]))
            i = min(j + 1, n)
        else:
            i += 1
    return regions


def python_regions(text: str) -> list[tuple[int, str, str]]:
    regions: list[tuple[int, str, str]] = []
    try:
        tokens = tokenize.generate_tokens(iter(text.splitlines(True)).__next__)
        for token in tokens:
            if token.type == tokenize.COMMENT:
                regions.append((token.start[0], "comment", token.string))
            elif token.type == tokenize.STRING:
                regions.append((token.start[0], "literal", token.string))
    except (tokenize.TokenError, IndentationError, SyntaxError):
        # An unparsable file is still worth the whole-file signals; give the
        # prose signals nothing rather than a wrong answer.
        return []
    return regions


def shell_regions(text: str) -> list[tuple[int, str, str]]:
    # Whole-line comments only. A trailing "#" may sit inside a quoted string,
    # and "f () {" is a function definition rather than an empty-parenthesis
    # scar, so nothing else in a shell file is treated as prose.
    regions = []
    for number, raw in enumerate(text.splitlines(), start=1):
        if raw.lstrip().startswith("#"):
            regions.append((number, "comment", raw.lstrip()[1:]))
    return regions


def markup_regions(text: str) -> list[tuple[int, str, str]]:
    # Markdown and XML are prose end to end.
    return [(1, "comment", text)]


REGION_READERS = {
    ".java": java_regions,
    ".py": python_regions,
    ".sh": shell_regions,
    ".md": markup_regions,
    ".xml": markup_regions,
}


def fold(body: str) -> str:
    """Drop a javadoc star margin and fold line breaks, so that a match is not
    lost to the place the author happened to wrap the line."""
    lines = [re.sub(r"^\s*\*+/?", "", ln) for ln in body.splitlines()]
    return " ".join(" ".join(lines).split())


# --------------------------------------------------------------------------
# The check
# --------------------------------------------------------------------------


def check_text(path: str, text: str) -> list[Violation]:
    found: list[Violation] = []

    for number, raw in enumerate(text.splitlines(), start=1):
        if DIACRITICS.search(raw):
            found.append(Violation(path, number, "diacritics", raw))
        if FUNCTION_WORDS.search(raw):
            found.append(Violation(path, number, "words", raw))

    reader = REGION_READERS.get(Path(path).suffix)
    if reader is None:
        return found
    for line, kind, body in reader(text):
        folded = fold(body)
        if PAPER_NUMBER.search(folded):
            found.append(Violation(path, line, "paper-number", folded))
        if kind == "literal" and LITERAL_PAPER_NUMBER.search(folded):
            found.append(Violation(path, line, "paper-number", folded))
        if EMPTY_PARENS.search(folded):
            found.append(Violation(path, line, "empty-parens", folded))
    return found


def check_repository(root: Path) -> tuple[list[Violation], int]:
    paths = files_in_scope(root)
    found: list[Violation] = []
    for relative in paths:
        text = (root / relative).read_text(encoding="utf-8", errors="replace")
        found.extend(check_text(relative, text))
    return found, len(paths)


# --------------------------------------------------------------------------
# Self-test: inject one fault of each kind and require every one to be caught
# --------------------------------------------------------------------------

CLEAN_JAVA = """package iuauoosp.cli;

/**
 * A runner with nothing wrong with it.
 *
 * <p>The bound is recomputed from its definition rather than read from an
 * earlier artifact, and the denominator is printed with every count.
 */
public final class Sample {
    public static void main(String[] args) {
        // The maximum is printed next to the median, because an upper bound
        // needs the maximum.
        System.out.printf("bound violations : %d / %d%n", 0, 250);
    }
}
"""

INJECTIONS = [
    (
        "diacritics",
        "A runner with nothing wrong with it.",
        "Định lý 5 và cận trên",
    ),
    (
        "words",
        "earlier artifact, and the denominator is printed with every count.",
        "khong duoc trich nhu ket qua hieu nang.",
    ),
    (
        "paper-number",
        '"bound violations : %d / %d%n"',
        '"(26) |mu_P-mu_q| <= sigma_part : %d / %d%n"',
    ),
    (
        "paper-number",
        " * <p>The bound is recomputed from its definition rather than read from an\n"
        " * earlier artifact,",
        " * <p>The bound is recomputed from its definition, and the whole Theorem\n"
        " * 8-14 chain rests on it,",
    ),
    (
        "empty-parens",
        "A runner with nothing wrong with it.",
        "A runner () with nothing wrong with it.",
    ),
]


def self_test() -> int:
    failures = 0

    clean = check_text("Sample.java", CLEAN_JAVA)
    if clean:
        failures += 1
        print("FAIL  the clean control file was reported as violating:")
        for v in clean:
            print(f"        {v}")
    else:
        print("pass  clean control file: no violation")

    for signal, before, after in INJECTIONS:
        occurrences = CLEAN_JAVA.count(before)
        if occurrences != 1:
            failures += 1
            print(
                f"FAIL  injection for {signal} did not land: the text it replaces "
                f"occurs {occurrences} times in the control file, not once"
            )
            continue
        injected = CLEAN_JAVA.replace(before, after, 1)
        if injected == CLEAN_JAVA:
            failures += 1
            print(f"FAIL  injection for {signal} left the file unchanged")
            continue
        caught = [v for v in check_text("Sample.java", injected) if v.signal == signal]
        if not caught:
            failures += 1
            other = check_text("Sample.java", injected)
            print(f"FAIL  {signal} was injected and not caught")
            for v in other:
                print(f"        caught instead: {v}")
        else:
            print(f"pass  {signal}: injected and caught at line {caught[0].line}")

    # The other three languages get the whole-file signals; check one of them
    # so that a broken extension table does not pass unnoticed.
    for name, body in (
        ("t.py", '# khong duoc trich\nx = 1\n'),
        ("t.sh", "# khong duoc trich\necho hi\n"),
        ("t.md", "The bound khong duoc trich.\n"),
    ):
        if not check_text(name, body):
            failures += 1
            print(f"FAIL  Vietnamese in {name} was not caught")
        else:
            print(f"pass  Vietnamese in {name} caught")

    # A shell function definition must not read as an empty-parenthesis scar.
    if check_text("t.sh", "publish () {\n  echo hi\n}\n"):
        failures += 1
        print("FAIL  a shell function definition was reported as a scar")
    else:
        print("pass  shell function definition is not a scar")

    # The exemption this file grants itself is only defensible if the content it
    # exempts really would be refused. Check that, so the exemption cannot
    # quietly become a place where anything at all is allowed to sit.
    own = check_text(
        Path(__file__).name,
        Path(__file__).read_text(encoding="utf-8"),
    )
    if not own:
        failures += 1
        print(
            "FAIL  this file is exempt from the check but would pass it anyway, "
            "so the exemption is hiding nothing and the fixtures are not real"
        )
    else:
        signals = sorted({v.signal for v in own})
        print(f"pass  the exempt file itself would be refused: {signals}")

    print()
    print(
        f"self-test: {len(INJECTIONS)} injections + 6 controls, {failures} failed"
    )
    return 1 if failures else 0


def main(argv: list[str]) -> int:
    root = Path(
        subprocess.run(
            ["git", "rev-parse", "--show-toplevel"],
            cwd=Path(__file__).resolve().parent,
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
    )

    if "--self-test" in argv:
        return self_test()

    violations, scanned = check_repository(root)

    # The denominator is printed with the count: "no violation" over no file
    # scanned is unverified rather than passed.
    by_signal: dict[str, int] = {}
    for v in violations:
        by_signal[v.signal] = by_signal.get(v.signal, 0) + 1

    print(f"source files scanned : {scanned}")
    print(
        f"  exempt       : 1 ({Path(__file__).name}, which has to contain one "
        "instance of every fault)"
    )
    for signal in ("diacritics", "words", "paper-number", "empty-parens"):
        print(f"  {signal:<13}: {by_signal.get(signal, 0)}")

    if not violations:
        print("\nAll scanned source is English and free of paper numbering.")
        return 0

    print()
    for v in violations:
        print(v)
    print(
        f"\nREFUSED: {len(violations)} violation(s) in {scanned} scanned files. "
        "Source is English-only, and objects are named rather than numbered."
    )
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
