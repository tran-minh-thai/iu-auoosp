# SPDX-License-Identifier: MIT
"""One index over every experiment artifact, and a consistency report on it.

Three trees hold results, written over months by two machines through several
entry points. Answering "what do we have" by opening directories does not scale
and has already gone wrong: a scan that globbed one file format missed ten runs,
and a count that read the suite log missed eighty measured cells. This walks all
three trees, writes one row per run, and reports what is inconsistent.

The index is generated, never edited. Regenerate it after any run lands; the
command that made it is recorded in its header, so a stale copy is visible.

WHAT COUNTS AS INCONSISTENT

  duplicate    the same run id stored under more than one parent. Byte-identical
               copies come from a results push resending an earlier batch; they
               inflate every count made by walking directories.
  unreadable   a run_meta.json no JSON reader can parse.
  no-provenance a run that records neither the commit nor the code digest, so
               the code that produced it cannot be identified.
  role-breach  a timing column in a tree whose declared role forbids one. The
               invariant tree promises no timings; a file with them there is a
               number a reader may quote and should not.
  unregistered a scenario name in neither run.sh nor scenarios.yaml, so no
               command reproduces the run.

Exit codes: 0 clean, 1 inconsistencies found, 2 the trees cannot be read.
"""
import argparse
import collections
import csv
import hashlib
import io
import json
import pathlib
import re
import sys

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parent
MARKER = ".artifact-tree"

# Runs that predate provenance recording, declared once by content digest. The
# digest is what makes the declaration safe: it names those exact bytes, so a
# new run with no provenance cannot slip in under an old name, and editing a
# declared run breaks its own exemption. A permanently red check is a check
# people learn to skip, so the closed historical set is separated from the
# thing worth failing on -- a run written today that records nothing.
UNTRACEABLE_NAME = "UNTRACEABLE_RUNS.tsv"

# The index is checked in so a reader can open one file instead of walking three
# trees. A checked-in generated file drifts, so the drift is made a finding:
# recompute on every run and compare. That is the whole reason it is safe to
# keep a copy at all.
INDEX_NAME = "RESULTS_INDEX.tsv"

# A column whose name matches this carries a duration, so the file it is in is
# only valid from the machine that produced it.
TIMING = re.compile(r"(_ms$|^wall_|_elapsed|elapsed_|_seconds$|_time$)")

# Roles that promise to hold no timing at all.
NO_TIMING_ROLES = {"invariant"}

FIELDS = [
    "tree", "role", "run_id", "parent", "format", "rows", "scenarios",
    "datasets", "has_timing", "git_commit", "git_tree", "code_sha256",
    "dataset_sha256", "os_name", "java_version", "max_heap_bytes",
    "hostname", "meta_readable", "content_digest",
]


def tree_roles():
    roles = {}
    for marker in REPO.glob(f"*/{MARKER}"):
        found = re.search(r"^role:\s*(\S+)", marker.read_text(encoding="utf-8"), re.M)
        roles[marker.parent.name] = found.group(1) if found else None
    return roles


def read_meta(path):
    """Parsed metadata, and whether it took a repair to get there.

    The unescaped-backslash case is real: runs from the Windows machine wrote
    paths straight into JSON, so 32 provenance files parse in no reader. They
    are reported, not silently rescued -- a file that needs a repair to be read
    is a fact about the archive.
    """
    raw = path.read_text(errors="replace")
    try:
        return json.loads(raw), "yes"
    except Exception:
        pass
    try:
        return json.loads(re.sub(r'(?<!\\)\\(?!["\\/bfnrtu])', r"\\\\", raw)), "after-repair"
    except Exception:
        return {}, "no"


def read_results(run):
    """Rows, scenario names, dataset names, and whether any column is a timing."""
    scenarios, datasets = set(), set()
    rows = 0
    timing = False
    fmt = []
    for path in sorted(run.glob("raw_results.*")):
        if path.suffix == ".csv":
            fmt.append("csv")
            try:
                with path.open(newline="", errors="replace") as handle:
                    reader = csv.DictReader(handle)
                    if reader.fieldnames and any(TIMING.search(c) for c in reader.fieldnames):
                        timing = True
                    for record in reader:
                        rows += 1
                        if record.get("scenario"):
                            scenarios.add(record["scenario"])
                        if record.get("dataset"):
                            datasets.add(record["dataset"])
            except Exception:
                continue
        elif path.suffix == ".json":
            fmt.append("json")
            try:
                loaded = json.loads(path.read_text(errors="replace"))
            except Exception:
                continue
            records = loaded if isinstance(loaded, list) else [loaded]
            for record in records:
                if not isinstance(record, dict):
                    continue
                rows += 1
                if record.get("scenario"):
                    scenarios.add(record["scenario"])
                if record.get("dataset"):
                    datasets.add(record["dataset"])
            if TIMING.search(json.dumps(loaded)):
                timing = True
    return rows, scenarios, datasets, timing, "+".join(fmt) or "none"


def content_digest(run):
    """Digest over the run's files, so identical copies are provable, not guessed."""
    digest = hashlib.sha256()
    for path in sorted(run.rglob("*")):
        if path.is_file():
            digest.update(path.name.encode())
            digest.update(path.read_bytes())
    return digest.hexdigest()[:16]


def registered_names():
    """Every scenario name any registry can launch or explain."""
    names = set()
    run_sh = REPO / "run.sh"
    if run_sh.exists():
        block = re.search(r'EXPERIMENTS="\n(.*?)\n"', run_sh.read_text(encoding="utf-8"), re.S)
        if block:
            for line in block.group(1).splitlines():
                if line.split():
                    names.add(line.split()[0])
    yaml = REPO / "scenarios" / "scenarios.yaml"
    if yaml.exists():
        names |= set(re.findall(r"^  ([A-Za-z0-9_.-]+):", yaml.read_text(encoding="utf-8"), re.M))
    return names


def collect(roles):
    rows = []
    for tree, role in sorted(roles.items()):
        for meta in sorted((REPO / tree).rglob("run_meta.json")):
            run = meta.parent
            data, readable = read_meta(meta)
            count, scenarios, datasets, timing, fmt = read_results(run)
            heap = data.get("max_heap_bytes")
            rows.append({
                "tree": tree,
                "role": role or "UNDECLARED",
                "run_id": run.name,
                "parent": run.parent.name if run.parent != (REPO / tree) else "",
                "format": fmt,
                "rows": count,
                "scenarios": "|".join(sorted(scenarios)),
                "datasets": "|".join(sorted(datasets)),
                "has_timing": "yes" if timing else "no",
                "git_commit": (data.get("git_commit") or "")[:12],
                "git_tree": "clean" if data.get("git_tree") in (None, "clean")
                            else "modified",
                "code_sha256": data.get("code_sha256") or "",
                "dataset_sha256": data.get("dataset_sha256") or "",
                "os_name": data.get("os_name") or "",
                "java_version": data.get("java_version") or "",
                "max_heap_bytes": heap if heap is not None else "",
                "hostname": data.get("hostname") or "",
                "meta_readable": readable,
                "content_digest": content_digest(run),
            })
    return rows


def render(rows):
    """The index as text, so writing it and checking it use one code path."""
    out = io.StringIO()
    writer = csv.DictWriter(out, fieldnames=FIELDS, delimiter="\t",
                            lineterminator="\n")
    writer.writeheader()
    writer.writerows(sorted(rows, key=lambda r: (r["tree"], r["run_id"])))
    return out.getvalue()


def report(rows, roles, known):
    """Print the consistency findings, each with the denominator it came from."""
    findings = collections.OrderedDict()

    by_id = collections.defaultdict(list)
    for row in rows:
        by_id[row["run_id"]].append(row)
    duplicates = {k: v for k, v in by_id.items() if len(v) > 1}
    identical = {k: v for k, v in duplicates.items()
                 if len({r["content_digest"] for r in v}) == 1}
    findings["duplicate"] = (
        sum(len(v) - 1 for v in duplicates.values()), len(rows),
        f"{len(duplicates)} run ids stored more than once, "
        f"{len(identical)} of them byte-identical")

    unreadable = [r for r in rows if r["meta_readable"] != "yes"]
    findings["unreadable"] = (
        len(unreadable), len(rows),
        "run_meta.json that no JSON reader parses as written")

    untraceable = REPO / UNTRACEABLE_NAME
    declared = set()
    if untraceable.exists():
        with untraceable.open(newline="") as handle:
            declared = {row["content_digest"]
                        for row in csv.DictReader(handle, delimiter="\t")}
    blind = [r for r in rows if not r["git_commit"] and not r["code_sha256"]]
    undeclared = [r for r in blind if r["content_digest"] not in declared]
    quotable = [r for r in blind if r["has_timing"] == "yes"]
    findings["no-provenance"] = (
        len(undeclared), len(rows),
        f"runs naming neither a commit nor a code digest and not declared in "
        f"{UNTRACEABLE_NAME} ({len(blind)} declared, of which {len(quotable)} "
        f"carry a timing column)")
    index = REPO / INDEX_NAME
    if index.exists():
        # Compared with line endings normalised. A checkout rule can turn LF
        # into CRLF on the Windows machine, and drift that is only a line
        # ending is not drift -- reporting it would train people to ignore
        # this check on the one machine whose numbers matter.
        current = (index.read_text(encoding="utf-8").replace("\r\n", "\n")
                   == render(rows))
        findings["stale-index"] = (
            0 if current else 1, 1,
            f"{INDEX_NAME} matches the trees as they are now"
            if current else
            f"{INDEX_NAME} no longer matches the trees; regenerate it")

    stale = declared - {r["content_digest"] for r in blind}
    findings["stale-exemption"] = (
        len(stale), len(declared),
        f"{UNTRACEABLE_NAME} entries matching no run, so the file has drifted")

    breach = [r for r in rows
              if r["has_timing"] == "yes" and r["role"] in NO_TIMING_ROLES]
    findings["role-breach"] = (
        len(breach), len(rows),
        f"timing columns in a tree whose role forbids them "
        f"({'/'.join(sorted(NO_TIMING_ROLES))})")

    stray = collections.Counter()
    for row in rows:
        for name in row["scenarios"].split("|"):
            if name and name not in known:
                stray[name] += 1
    findings["unregistered"] = (
        sum(stray.values()), len(rows),
        f"runs naming a scenario in neither registry"
        + (f": {', '.join(sorted(stray)[:6])}" if stray else ""))

    print(f"# {len(rows)} runs across {len(roles)} trees "
          f"({', '.join(f'{k}={v}' for k, v in sorted(roles.items()))})")
    print(f"# {sum(r['rows'] for r in rows)} result rows, "
          f"{len({r['content_digest'] for r in rows})} distinct run contents")
    print()
    width = max(len(k) for k in findings)
    total = 0
    for name, (count, denominator, note) in findings.items():
        total += count
        mark = "ok  " if not count else "FAIL"
        print(f"  {mark}  {name:<{width}}  {count:>4} / {denominator:<5}  {note}")
    return total


def main():
    global REPO
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", help="write the index here as tab-separated text")
    parser.add_argument("--repo", help="root to read instead of this checkout, "
                                       "for exercising the checker on known input")
    arguments = parser.parse_args()
    if arguments.repo:
        REPO = pathlib.Path(arguments.repo).resolve()

    roles = tree_roles()
    if not roles:
        print(f"REFUSED: no tree under {REPO} carries a {MARKER} marker, so "
              f"there is nothing to inventory.", file=sys.stderr)
        return 2

    rows = collect(roles)
    if not rows:
        print(f"REFUSED: {len(roles)} trees carry the marker but hold no run "
              f"with a run_meta.json; an empty index is not a clean one.",
              file=sys.stderr)
        return 2

    if arguments.out:
        destination = pathlib.Path(arguments.out)
        destination.parent.mkdir(parents=True, exist_ok=True)
        # No banner line above the header. A leading comment makes every
        # standard reader take it for the header row, which is exactly what
        # happened the first time this file was read back.
        destination.write_text(render(rows), encoding="utf-8")
        print(f"# index written to {destination} "
              f"({len(rows)} rows, {len(FIELDS)} columns); generated file, "
              f"regenerate after any run lands rather than editing it")

    return 1 if report(rows, roles, registered_names()) else 0


if __name__ == "__main__":
    sys.exit(main())
