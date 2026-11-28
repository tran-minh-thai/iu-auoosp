#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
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
    python3 tools/check_source_english.py --rev HEAD # read a commit, not the disk
    python3 tools/check_source_english.py --staged   # read the index
    python3 tools/check_source_english.py --self-test

Which tree to read depends on what the caller is about to do. A publish sends a
commit, so the publish gate reads HEAD alone; a build compiles the disk, so the
build gate reads the disk -- and also HEAD, because a violation already
committed is on its way out whether or not the copy on disk has been fixed. A
commit records the index, so the pre-commit hook reads that, and pointedly not
HEAD: a hook on HEAD would refuse the commit that fixes HEAD. On a clean tree
all three agree, but that is a fact about the tree at that moment and not a
property to rely on, so the report names which one it read.

The self-test injects one fault of each kind into a copy of a real file and
fails unless every one of them is caught, and unless the clean copy passes. It
also asserts that each injection actually landed, because a check that reports
"not caught" for an injection that silently failed to apply is indistinguishable
from a check that does not work.
"""

from __future__ import annotations

import re
import subprocess
import pathlib
import sys
import tempfile
import tokenize
from pathlib import Path

# ".txt" is here because a runbook is source too: it is read by whoever runs the
# experiments, and it was the one extension a Vietnamese file could enter through.
# An exclusion list written by extension goes stale at exactly the moment someone
# adds a kind of file nobody thought of, so widen it rather than trust the gap.
#
# The Windows and configuration extensions were added after a batch file printed
# "arm ghi duoc =" and "THIEU" for weeks: it was never scanned, so nothing could
# refuse it. Their text is checked line by line only; no region reader exists
# for them, so the paper-number and empty-parenthesis signals do not apply.
SOURCE_EXTENSIONS = {
    ".java", ".py", ".sh", ".xml", ".md", ".txt",
    ".bat", ".cmd", ".ps1", ".yaml", ".yml",
}

# A directory holding any of these is a directory some run wrote into.
RUN_MARKERS = ("run_meta.json", "runs.tsv", "environment.md")

# Placed at the root of a directory that holds measurement artifacts. Everything
# beneath it is data, not source, and is not read for language.
ARTIFACT_TREE_MARKER = ".artifact-tree"

DIACRITICS = re.compile(
    "[àáâãèéêìíòóôõùúýăđĩũơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ"
    "ÀÁÂÃÈÉÊÌÍÒÓÔÕÙÚÝĂĐĨŨƠƯẠẢẤẦẨẪẬẮẰẲẴẶẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỴỶỸ]"
)

# The first eight words alone let a whole run script through: "Chay TRON BO thuc
# nghiem hieu nang tren MAY DOC LAP" contains none of them. The second group is
# the words that script did use; each was measured against every file in scope
# and matched nothing else, so it adds no false positive. The match runs over
# whole lines, identifiers included, so a word that is also a plausible variable
# name (such as "neu", an array in the MAUE port) must not be added.
FUNCTION_WORDS = re.compile(
    r"\b(?:khong|duoc|cua|nen|voi|la|va|thi"
    r"|phai|chua|nhung|trong|tren|khi|nay|thuc|nghiem|hieu|kich|chep|nguoc"
    r"|truong|chieu|thoat|khac|truoc|trich|tuyen|muc|chay|thieu|ghi)\b",
    re.IGNORECASE,
)

PAPER_NUMBER = re.compile(
    r"§\s*\d"
    # The separator is not only whitespace. A scenario id written TABLE-1.4 --
    # a draft table number of the paper, embedded in a Java string and carried
    # into every artifact it wrote -- passed this gate for weeks because the
    # pattern demanded a space. Hyphen and dot are allowed here; underscore is
    # not, because identifiers such as hash_table_2 are ordinary code.
    r"|\b(?:theorem|lemma|definition|proposition|corollary|equation|section|table|figure)"
    r"[\s.\-]+\d"
    # With no separator at all. theorem17_violations -- a column name written into
    # every artifact of one runner -- and Figure1_SelectionGapDistribution.pdf in
    # the scenario registry both passed because a separator was required. Only
    # words that never carry a digit in ordinary code are listed; table and
    # section are left out for the reason given above.
    r"|\b(?:theorem|lemma|proposition|corollary|figure)\d",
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


WORKTREE = "worktree"
INDEX = "index"


class Tree:
    """The files to check and their content: working tree, index, or a commit.

    Which of the three is correct depends on what the caller is about to do. A
    build compiles what is on disk. A commit records the index, which is
    neither the disk -- unstaged edits are not being committed -- nor HEAD,
    which is the commit before this one. A publish sends a commit. Reading one
    while acting on another means the check describes something other than what
    happens.
    """

    def __init__(self, root: Path, source: str = WORKTREE) -> None:
        self.root = root
        self.source = source

    def label(self) -> str:
        if self.source == WORKTREE:
            return "the working tree"
        if self.source == INDEX:
            return "the index, which is what a commit would record"
        return f"commit {self.source}"

    def _git(self, arguments: list[str]) -> str:
        return subprocess.run(
            ["git"] + arguments,
            cwd=self.root,
            capture_output=True,
            text=True,
            check=True,
        ).stdout

    def paths(self) -> list[str]:
        if self.source in (WORKTREE, INDEX):
            # git ls-files lists the index in both cases. For the working tree
            # that is the right list too: an unstaged file is not tracked, and
            # untracked files are out of scope by design.
            out = self._git(["ls-files", "-z"])
        else:
            out = self._git(["ls-tree", "-r", "-z", "--name-only", self.source])
        return [p for p in out.split("\0") if p]

    def read(self, relative: str) -> str:
        if self.source == WORKTREE:
            return (self.root / relative).read_text(
                encoding="utf-8", errors="replace"
            )
        # ":0:path" is stage zero of the index, which is the content a commit
        # would record. Plain ":path" means the same thing only while no merge
        # is in progress, and being explicit costs nothing.
        spec = f":0:{relative}" if self.source == INDEX else f"{self.source}:{relative}"
        blob = subprocess.run(
            ["git", "show", spec],
            cwd=self.root,
            capture_output=True,
            check=True,
        ).stdout
        return blob.decode("utf-8", errors="replace")


def written_by_a_run(relative: str, marker_directories: set[str]) -> bool:
    # Read off the file list rather than off the disk, so that the answer comes
    # from the same tree as everything else. Asking the filesystem while
    # checking a commit would mix the two.
    directory = str(Path(relative).parent)
    while True:
        if directory in marker_directories:
            return True
        if directory in (".", "", "/"):
            return False
        directory = str(Path(directory).parent)


def relative_key(path, root) -> str:
    """The path of `path` under `root`, in the form git ls-files uses.

    Forward slashes, always. str() on a Windows path gives backslashes, and the
    strings this is compared against come from git, which never does -- so on
    Windows the comparison silently never matched. Kept as its own function so
    the self-test can hand it Windows paths on any machine and see the answer.
    """
    return path.relative_to(root).as_posix()


def files_in_scope(tree: Tree) -> list[str]:
    # This file is exempt from its own check, and cannot be anything else: the
    # self-test has to contain one real instance of every fault it injects, and
    # the module docstring has to be able to quote them. The exemption is this
    # file's own identity rather than its name, so it survives a rename and
    # covers nothing else; the report prints it so that it stays visible.
    try:
        # as_posix, not str. The paths on the other side of this comparison come
        # from git ls-files, which always uses forward slashes; str() gives
        # backslashes on Windows, so the comparison never matched there and this
        # file was scanned like any other. It contains one real instance of every
        # fault by design, so the gate refused its own repository on that machine
        # -- and the response had been to disable the gate rather than fix it.
        self_relative = relative_key(Path(__file__).resolve(), tree.root)
    except ValueError:
        # Checking a repository this file does not live in, which happens only
        # in the self-test. Nothing to exempt there.
        self_relative = None
    paths = tree.paths()
    marker_directories = {
        str(Path(p).parent) for p in paths if Path(p).name in RUN_MARKERS
    }
    # A run marker names the directory that one run wrote. An artifact TREE is
    # wider than that: it holds a README describing the tree, and sometimes an
    # archive directory with no run inside it at all, both of which sit ABOVE the
    # run directories and were therefore still being scanned as source.
    #
    # The boundary is declared by a file at the root of the tree rather than
    # inferred, because inferring it from "some descendant holds a run" makes the
    # repository root itself qualify, and the check would then exclude everything.
    # A declared marker also cannot creep: adding a tree means adding the file to
    # it, which is visible in a diff.
    tree_roots = tuple(
        str(Path(p).parent) + "/" for p in paths if Path(p).name == ARTIFACT_TREE_MARKER
    )
    return [
        p
        for p in paths
        if Path(p).suffix in SOURCE_EXTENSIONS
        and not written_by_a_run(p, marker_directories)
        and not p.startswith(tree_roots)
        and p != self_relative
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


SHELL_QUOTED = re.compile(r'"(?:[^"\\]|\\.)*"|\'[^\']*\'')
SHELL_HEREDOC = re.compile(r"<<-?\s*['\"]?(\w+)['\"]?")


def shell_regions(text: str) -> list[tuple[int, str, str]]:
    # Whole-line comments, quoted strings and here-document bodies. Reading only
    # comments let "(§4 ...)" through inside an echo: what a script PRINTS is
    # prose too, and the part a user reads most. "f () {" stays out, because it
    # is neither quoted nor a comment. Quoted strings are read as "comment", not
    # "literal": the standalone "(26)" rule is for Java and Python literals, and
    # shell strings carry exit-code lists and printf formats instead.
    regions = []
    terminator = None
    for number, raw in enumerate(text.splitlines(), start=1):
        if terminator is not None:
            if raw.strip() == terminator:
                terminator = None
            else:
                regions.append((number, "comment", raw))
            continue
        if raw.lstrip().startswith("#"):
            regions.append((number, "comment", raw.lstrip()[1:]))
            continue
        for quoted in SHELL_QUOTED.finditer(raw):
            regions.append((number, "comment", quoted.group(0)[1:-1]))
        heredoc = SHELL_HEREDOC.search(raw)
        if heredoc:
            terminator = heredoc.group(1)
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
    # Read whole, like markup. These suffixes were in scope for the word and
    # diacritic signals but had no reader here, so the paper-number check never
    # ran on them: a TABLE-1.4 key and ten Figure<n>_ names sat in the scenario
    # registry while the check reported the tree clean.
    ".yaml": markup_regions,
    ".yml": markup_regions,
    ".bat": markup_regions,
    ".cmd": markup_regions,
    ".ps1": markup_regions,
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


def check_repository(tree: Tree) -> tuple[list[Violation], int]:
    paths = files_in_scope(tree)
    found: list[Violation] = []
    for relative in paths:
        found.extend(check_text(relative, tree.read(relative)))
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


def each_mode_reads_its_own_tree() -> list[str]:
    """Prove each mode reads its own tree, in both directions.

    One direction alone proves nothing: a mode that reported nothing whatever
    would pass "the disk fault is not reported", and a mode that had quietly
    fallen back to the disk would pass "the committed fault is reported". The
    three trees are walked apart from each other in turn -- on disk only, then
    staged, then committed -- so that each mode is asked about a state where
    the three disagree.
    """
    problems: list[str] = []
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        sample = root / "Sample.java"
        run = lambda *a: subprocess.run(
            ["git"] + list(a), cwd=root, capture_output=True, check=True
        )
        run("init", "-q")
        run("config", "user.email", "self-test@example.invalid")
        run("config", "user.name", "self test")

        # Committed clean, dirty on disk.
        sample.write_text(CLEAN_JAVA, encoding="utf-8")
        run("add", "Sample.java")
        run("commit", "-q", "-m", "clean")
        sample.write_text(
            CLEAN_JAVA.replace(
                "A runner with nothing wrong with it.",
                "khong duoc trich nhu ket qua hieu nang.",
                1,
            ),
            encoding="utf-8",
        )
        if not check_repository(Tree(root, WORKTREE))[0]:
            problems.append(
                "the working tree holds a fault and the working-tree mode "
                "reported nothing, so the harness itself is broken"
            )
        if check_repository(Tree(root, "HEAD"))[0]:
            problems.append(
                "a fault on disk but not in the commit was reported by --rev "
                "HEAD, so --rev is reading the disk"
            )

        # The index still matches HEAD here, since the fault was never staged.
        if check_repository(Tree(root, INDEX))[0]:
            problems.append(
                "a fault on disk was reported by --staged before it was "
                "staged, so --staged is reading the disk"
            )
        run("add", "Sample.java")
        if not check_repository(Tree(root, INDEX))[0]:
            problems.append(
                "a staged fault went unreported by --staged, so --staged is "
                "not reading the index"
            )
        if check_repository(Tree(root, "HEAD"))[0]:
            problems.append(
                "a staged but uncommitted fault was reported by --rev HEAD, "
                "so --rev is reading the index"
            )

        # Committed dirty, clean on disk: the same test from the other side.
        run("commit", "-q", "-m", "fault")
        sample.write_text(CLEAN_JAVA, encoding="utf-8")
        if check_repository(Tree(root, WORKTREE))[0]:
            problems.append(
                "the working tree is clean and the working-tree mode still "
                "reported a fault, so it is reading the commit"
            )
        if not check_repository(Tree(root, "HEAD"))[0]:
            problems.append(
                "a fault in the commit but not on disk went unreported by "
                "--rev HEAD, so --rev is not reading the commit"
            )
    return problems


def self_test(root: Path) -> int:
    failures = 0
    controls = 0

    clean = check_text("Sample.java", CLEAN_JAVA)
    controls += 1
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
        ("t.bat", "  Write-Host $status 'arm ghi duoc =' $rows.Count\n"),
        ("t.yaml", "note: THIEU mot lan chay\n"),
    ):
        controls += 1
        if not check_text(name, body):
            failures += 1
            print(f"FAIL  Vietnamese in {name} was not caught")
        else:
            print(f"pass  Vietnamese in {name} caught")

    # The shape that actually got through: no comment line at all, the prose
    # sits in what the script prints, and it uses none of the first eight words.
    for name, body, signal in (
        ("t.sh", 'echo "  3. Moi tuyen bo hieu nang phai qua BON QUY TAC"\n', "words"),
        ("t.sh", 'echo "=== ENVIRONMENT RECORD (§3) ==="\n', "paper-number"),
        ("t.sh", "cat <<'EOF'\nsee §4 of the protocol\nEOF\n", "paper-number"),
        # The three shapes that passed the check until 2026-09-26, verbatim.
        ("scenarios.yaml", "  TABLE-1.4:\n    runner: none\n", "paper-number"),
        ("scenarios.yaml", "    outputs: [tab_regime_probe, Figure1_SelectionGapDistribution.pdf]\n",
         "paper-number"),
        ("Sample.java", 'class S { void f() { m.put("theorem17_violations", n); } }\n', "paper-number"),
    ):
        controls += 1
        if not [v for v in check_text(name, body) if v.signal == signal]:
            failures += 1
            print(f"FAIL  {signal} in printed shell text was not caught: {body!r}")
        else:
            print(f"pass  {signal} in printed shell text caught")

    # Ordinary code that carries a digit next to one of the words must pass.
    for name, body in (
        ("t.bat", "if($rows.Count -eq 14){'OK'}\n"),
        ("Sample.java", 'class S { String t = "hash_table_2"; String u = "table2"; }\n'),
        ("t.yaml", "  SC48:\n    runner: iuauoosp.cli.RunTraversalBaseline\n"),
    ):
        controls += 1
        numbers = [v for v in check_text(name, body) if v.signal == "paper-number"]
        if numbers:
            failures += 1
            print(f"FAIL  ordinary code reported as a paper number: {numbers[0]}")
        else:
            print(f"pass  ordinary code in {name} is not a paper number")

    # A shell function definition must not read as an empty-parenthesis scar.
    controls += 1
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
    controls += 1
    if not own:
        failures += 1
        print(
            "FAIL  this file is exempt from the check but would pass it anyway, "
            "so the exemption is hiding nothing and the fixtures are not real"
        )
    else:
        signals = sorted({v.signal for v in own})
        print(f"pass  the exempt file itself would be refused: {signals}")

    # And the exemption must actually apply. It is compared against paths from
    # git ls-files, which are always forward-slashed; building the comparison
    # string with str() instead of as_posix() silently broke it on Windows, and
    # the gate then refused its own repository with sixteen violations from its
    # own fixtures. This control fails on every platform if that regresses,
    # because it asks the question directly rather than by platform.
    # The real repository, not the temporary one the injections use: the
    # exemption is about this file's place in the tree it actually lives in.
    own_path = Path(__file__).resolve()
    in_scope = files_in_scope(Tree(own_path.parent.parent, WORKTREE))
    listed = [p for p in in_scope if Path(p).name == own_path.name]
    controls += 1
    if listed:
        failures += 1
        print(f"FAIL  the exempt file is still in scope as {listed[0]}, so its "
              f"deliberate fixtures count as violations")
    else:
        print("pass  the exemption applies: the exempt file is not in scope")

    # The same question under Windows path semantics, which is where it failed.
    # The control above passes on POSIX whether the key is built with str() or
    # as_posix(), so on its own it proves nothing here -- this one does, on any
    # machine, because PureWindowsPath does not care what machine it runs on.
    controls += 1
    windows_key = relative_key(
        pathlib.PureWindowsPath("C:/repo/tools/check_source_english.py"),
        pathlib.PureWindowsPath("C:/repo"),
    )
    if windows_key != "tools/check_source_english.py":
        failures += 1
        print(f"FAIL  under Windows path semantics the exemption key is "
              f"{windows_key!r}, which no git listing ever produces, so the "
              f"exempt file would be scanned there")
    else:
        print("pass  the exemption key is forward-slashed under Windows semantics")

    problems = each_mode_reads_its_own_tree()
    controls += 1
    if problems:
        failures += len(problems)
        for problem in problems:
            print(f"FAIL  {problem}")
    else:
        print("pass  each mode reads its own tree: disk, index, commit")

    # The scope must not depend on which tree is read. If it did, a publish
    # gate and a build gate would disagree about what they cover, and the
    # difference would show up as a file quietly going unchecked.
    worktree_scope = set(files_in_scope(Tree(root, WORKTREE)))
    head_scope = set(files_in_scope(Tree(root, "HEAD")))
    only_here = sorted(worktree_scope - head_scope)
    only_there = sorted(head_scope - worktree_scope)
    controls += 1
    if only_here or only_there:
        # Not a failure by itself: an uncommitted new source file is a real and
        # legitimate difference. It is printed because a silent difference is
        # what would hide a real one.
        print(
            f"note  scope differs between the two trees: "
            f"{len(only_here)} only in the working tree, "
            f"{len(only_there)} only in HEAD"
        )
        for path in (only_here + only_there)[:5]:
            print(f"        {path}")
    else:
        print(f"pass  both trees cover the same {len(head_scope)} files")

    print()
    print(
        # Counted, not written down. The literal said 8 while nine controls ran,
        # and a summary that undercounts its own checks is the same disease the
        # gate exists to catch, one size smaller.
        # Counted from the outcomes printed, not written down: the literal said
        # eight while nine controls ran, and a self-test that miscounts its own
        # checks is the disease this gate exists to catch, one size smaller.
        f"self-test: {len(INJECTIONS)} injections + {controls} controls, "
        f"{failures} failed"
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
        return self_test(root)

    source = WORKTREE
    if "--staged" in argv:
        source = INDEX
    if "--rev" in argv:
        if source == INDEX:
            print("--staged and --rev name different trees; pick one",
                  file=sys.stderr)
            return 2
        position = argv.index("--rev")
        if position + 1 >= len(argv):
            print("--rev needs a commit, for example: --rev HEAD", file=sys.stderr)
            return 2
        source = argv[position + 1]
        try:
            subprocess.run(
                ["git", "rev-parse", "--verify", f"{source}^{{commit}}"],
                cwd=root,
                capture_output=True,
                check=True,
            )
        except subprocess.CalledProcessError:
            print(f"not a commit: {source}", file=sys.stderr)
            return 2

    tree = Tree(root, source)
    violations, scanned = check_repository(tree)

    # The denominator is printed with the count: "no violation" over no file
    # scanned is unverified rather than passed.
    by_signal: dict[str, int] = {}
    for v in violations:
        by_signal[v.signal] = by_signal.get(v.signal, 0) + 1

    # Which tree was read is printed, not inferred. A report that does not say
    # so can be read as describing the disk when it described a commit.
    print(f"checked              : {tree.label()}")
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
    # A Windows console defaults to cp1252, and every violation this tool prints
    # is by definition text it could not encode. Reporting a fault must not
    # itself raise; the run that found this crashed inside print().
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    sys.exit(main(sys.argv[1:]))
