# SPDX-License-Identifier: MIT
"""Inject faults into the history gate, and run the runbook's resync commands.

Two things are tested, both on synthetic repositories built to reproduce the
2026-09-25 rewrite: a clean commit, two "old" commits carrying a marker string,
the same two commits rewritten without it, and a COMMIT_MAP.tsv pairing them.

1. tools/history_gate.sh. The case that matters is the merge: a checkout from
   before the rewrite, merged by hand with the new main, pushes as a
   fast-forward and carries the old commits back. A gate that only followed
   first parents would pass it.

2. The resync section of MEASUREMENT_RUNBOOK.md, executed as written. Its bash
   blocks are read out of the runbook, not copied here, so a runbook edit that
   breaks them fails this test. Only two things are substituted: the machine's
   checkout path, and /tmp, which becomes a private directory.

    python3 tools/test_history_gate.py               # this gate and runbook
    python3 tools/test_history_gate.py OTHER_GATE     # another gate version
"""

import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parent
GATE = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else \
    HERE / "history_gate.sh"
RUNBOOK = REPO / "MEASUREMENT_RUNBOOK.md"
SECTION = "## First: resynchronise after the history rewrite"
MACHINE_CHECKOUT = "/c/iu-auoosp"
MARKER = "session-path-that-must-go"

ENV = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@example.org",
           GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.org",
           GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")


def git(cwd, *args, check=True):
    result = subprocess.run(["git", *args], cwd=cwd, env=ENV,
                            capture_output=True, text=True)
    if check and result.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)}: {result.stderr.strip()}")
    return result.stdout.strip()


def commit_file(repo, path, text, message):
    target = repo / path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text, encoding="utf-8")
    git(repo, "add", "-A")
    git(repo, "commit", "-q", "-m", message)
    return git(repo, "rev-parse", "HEAD")


def build(base):
    """server.git holds the rewritten history; old/ is a pre-rewrite checkout."""
    server = base / "server.git"
    git(base, "init", "-q", "--bare", "-b", "main", str(server))
    dev = base / "dev"
    git(base, "init", "-q", "-b", "main", str(dev))
    commit_file(dev, "README.md", "clean\n", "clean prefix")
    old1 = commit_file(dev, "results-probe/a/run_meta.json",
                       f'{{"file": "{MARKER}/a"}}\n', "old one")
    old2 = commit_file(dev, "datasets/b.report.json",
                       f'{{"source": "{MARKER}/b"}}\n', "old two")
    git(dev, "remote", "add", "origin", str(server))
    git(dev, "push", "-q", "origin", "main")
    old = base / "old"
    git(base, "clone", "-q", str(server), str(old))
    # Results committed on the measurement machine whose push never happened.
    commit_file(old, "iuno-results/20260930-local/run_meta.json",
                '{"git_commit": "x"}\n', "Results that were never pushed")

    git(dev, "reset", "-q", "--hard", "HEAD~2")
    new1 = commit_file(dev, "results-probe/a/run_meta.json",
                       '{"file": "<scratch>/a"}\n', "old one")
    new2 = commit_file(dev, "datasets/b.report.json",
                       '{"source": "<scratch>/b"}\n', "old two")
    commit_file(dev, "COMMIT_MAP.tsv",
                "# a comment line\nold_commit\tnew_commit\tsubject\n"
                f"{old1}\t{new1}\told one\n{old2}\t{new2}\told two\n", "map")
    git(dev, "push", "-q", "-f", "origin", "main")
    return server, dev, old, (old1, old2)


def gate(root):
    script = f'. "{GATE}"; refuse_if_history_was_rewritten "{root}" 7'
    result = subprocess.run(["bash", "-c", script], env=ENV,
                            capture_output=True, text=True)
    return result.returncode, result.stdout + result.stderr


def report(name, ok, detail=""):
    print(f"  {'PASS' if ok else 'FAIL'}  {name}")
    if not ok:
        print(f"          {detail.strip()[:500]}")
    return ok


def gate_cases(base):
    server, dev, old, (old1, _) = build(base)
    results = []

    code, out = gate(dev)
    results.append(report("clean history passes, with both denominators",
                          code == 0 and "2 rewritten commits" in out
                          and "0 in common" in out, out))

    # The realistic shape: the old history with the new files laid on top, as
    # happens when files are copied across instead of pulled. A checkout with
    # no map at all cannot occur, since the gate arrives together with the map.
    carried = base / "carried"
    shutil.copytree(old, carried)
    git(carried, "fetch", "-q", "origin")
    git(carried, "checkout", "-q", "origin/main", "--", "COMMIT_MAP.tsv")
    git(carried, "commit", "-q", "-m", "copy the map across")
    code, out = gate(carried)
    results.append(report("old commits as direct ancestors are refused",
                          code == 7 and "2 of the 2 commits" in out, out))

    merged = base / "merged"
    git(base, "clone", "-q", str(server), str(merged))
    git(merged, "fetch", "-q", str(old), "main:oldmain")
    git(merged, "merge", "-q", "-X", "ours", "--allow-unrelated-histories",
        "-m", "resolved by hand", "oldmain", check=False)
    git(merged, "add", "-A")
    git(merged, "commit", "-q", "-m", "resolved by hand", check=False)
    parents = git(merged, "rev-list", "--parents", "-n", "1", "HEAD").split()
    code, out = gate(merged)
    results.append(report("a hand-resolved merge with the old history is refused",
                          len(parents) == 3 and code == 7, f"parents={parents} {out}"))

    (dev / "COMMIT_MAP.tsv").rename(dev / "COMMIT_MAP.moved")
    code, out = gate(dev)
    results.append(report("a missing map is a refusal, not a pass",
                          code == 7 and "does not exist" in out, out))

    (dev / "COMMIT_MAP.tsv").write_text("# only a comment\nold_commit\tnew\n",
                                        encoding="utf-8")
    code, out = gate(dev)
    results.append(report("a map with no hash is a refusal, not a pass",
                          code == 7 and "lists no commit hash" in out, out))

    code, out = gate(REPO)
    results.append(report("this checkout passes",
                          code == 0 and "0 in common" in out, out))
    return results


def runbook_blocks():
    text = RUNBOOK.read_text(encoding="utf-8")
    start = text.index(SECTION)
    end = text.find("\n## ", start + len(SECTION))
    section = text[start:end if end != -1 else len(text)]
    return re.findall(r"```bash\n(.*?)```", section, re.S)


def run_runbook(old, scratch):
    """Every bash block of the section, in order, as written."""
    blocks = runbook_blocks()
    outputs = []
    for block in blocks:
        body = "\n".join(line for line in block.splitlines()
                         if line.strip() != f"cd {MACHINE_CHECKOUT}")
        body = body.replace("/tmp/", f"{scratch}/")
        result = subprocess.run(["bash", "-e", "-c", body], cwd=old, env=ENV,
                                capture_output=True, text=True)
        if result.returncode != 0:
            return blocks, outputs, f"block failed: {block[:80]!r}\n{result.stderr}"
        outputs.append(result.stdout)
    return blocks, outputs, None


def stray_branch_case(base):
    """An old local branch besides main: the check must say so and name it."""
    server, dev, old, _ = build(base)
    git(old, "branch", "old-experiment", "HEAD~1")
    scratch = base / "tmp"
    scratch.mkdir()
    blocks, outputs, error = run_runbook(old, scratch)
    if error:
        return [report("runbook with a stray old branch runs as written", False, error)]
    return [
        report("runbook: a stray old branch makes the check print more than 0",
               outputs[3].strip().splitlines()[-1:] != ["0"], outputs[3]),
        report("runbook: the listing names the stray branch, and only it",
               outputs[4].split() == ["refs/heads/old-experiment"], outputs[4]),
    ]


def runbook_case(base):
    server, dev, old, (old1, old2) = build(base)
    scratch = base / "tmp"
    scratch.mkdir()
    blocks, outputs, error = run_runbook(old, scratch)
    if error:
        return [report("runbook resync commands run as written", False, error)]

    everything = subprocess.run(
        "git cat-file --batch-all-objects --batch", shell=True, cwd=old,
        env=ENV, capture_output=True).stdout
    reachable = git(old, "rev-list", "--all").split()
    local_file = old / "iuno-results/20260930-local/run_meta.json"
    results = [
        report("runbook: the section has its five command blocks",
               len(blocks) == 5, f"found {len(blocks)}"),
        report("runbook: no old commit is reachable afterwards",
               old1 not in reachable and old2 not in reachable, str(reachable)),
        report("runbook: no object on the machine holds the old content",
               MARKER.encode() not in everything, "marker still present"),
        report("runbook: the results committed only on the machine are kept",
               local_file.is_file(), "local-only commit was lost"),
        report("runbook: the final check prints 0",
               outputs[3].strip().splitlines()[-1:] == ["0"], outputs[3]),
        report("runbook: the listing of stray names is empty",
               outputs[4].strip() == "", outputs[4]),
        report("runbook: the machine then passes the gate",
               gate(old)[0] == 0, gate(old)[1]),
    ]
    return results


def main():
    print(f"gate: {GATE}")
    results = []
    for step in (gate_cases, runbook_case, stray_branch_case):
        base = pathlib.Path(tempfile.mkdtemp())
        try:
            results += step(base)
        finally:
            shutil.rmtree(base, ignore_errors=True)
    failed = results.count(False)
    print(f"\n{len(results) - failed}/{len(results)} cases behaved as required")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
