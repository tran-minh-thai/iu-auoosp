"""Runs MAUE-Miner's occurrence selector on one (sequence, pattern) at a time.

Their selector is ``newsup``, published in
``wuc567/Pattern-Mining/MAUE-Miner/Algorithms/MAUE-Miner.py``. It is imported
from ``third_party/maue`` and called **unmodified** — the occurrence set reported
here is produced by their code.

``newsup`` reads two module-level globals that its own ``__main__`` binds before
calling it: ``Nextlist`` (per-sequence position index) and ``maxtime`` (the time
constraint). This probe binds them the same way their entry point does and
changes no algorithm. That is the same accommodation ``NettreePythonAdapter``
makes for NOSEP, and for the same reason: the function's signature invites a
direct call that the module's globals are required to make work.

Their model, mapped onto this project's constraints
---------------------------------------------------
``time_ok`` compares the timestamps of two **consecutive** matched positions, and
``compose_timestamp_scalability`` spaces timestamps a uniform 10 minutes apart.
So the constraint is ``t_{j+1} − t_j ≤ maxtime/600`` — a maximum distance, with
no span bound. Timestamps here are generated the same way, so the comparison runs
in their own setting rather than in one translated to ours.

Episode steps are single events, which makes ``p.data = [[a], [b], …]`` the shape
their own ``sandilinked`` builds, and makes ``len(p.data)`` the pattern length
that ``average_utility`` divides by.

Input, one instance per line on stdin::

    <instance_id> <sequence> <pattern> <max_distance>

Output::

    <instance_id> <count> <p0,p1,...;p0,p1,...;...>

Every returned occurrence is checked to be strictly increasing, to spell the
pattern, to respect the distance bound, and to be position-disjoint from the
others. Those are properties their algorithm is supposed to guarantee; checking
them is how this probe detects that it has driven their code into a state their
own entry point never produces, rather than silently reporting nonsense.
"""

from __future__ import annotations

import importlib.util
import sys
from datetime import datetime, timedelta
from pathlib import Path

UPSTREAM = Path(__file__).resolve().parents[2] / "third_party" / "maue" / "MAUE-Miner.py"


def _stub_unused_imports() -> list[str]:
    """Satisfies the module's top-level imports that this probe never exercises.

    Their file opens with ``from pm4py.objects.log.importer.xes import importer``
    and ``from memory_profiler import memory_usage``. Both serve ``read_xes`` and
    the timing harness; ``newsup`` touches neither. Installing placeholders in
    ``sys.modules`` lets their file be loaded **unmodified** — the alternative,
    editing out an import, would mean the algorithm under test is no longer
    literally theirs. Any attempt to actually use a stub raises rather than
    returning something plausible, so a code path that does need pm4py fails
    loudly instead of quietly producing a number.
    """
    import types

    class _Unavailable:
        def __init__(self, name):
            self._name = name

        def __getattr__(self, attribute):
            raise RuntimeError(
                f"{self._name}.{attribute} was stubbed out by maue_probe.py because the "
                f"occurrence selector does not need it. Reaching it means this probe is "
                f"exercising a different code path than intended.")

    installed = []
    chain = ["pm4py", "pm4py.objects", "pm4py.objects.log",
             "pm4py.objects.log.importer", "pm4py.objects.log.importer.xes"]
    for name in chain:
        module = types.ModuleType(name)
        sys.modules[name] = module
        installed.append(name)
    sys.modules["pm4py.objects.log.importer.xes"].importer = _Unavailable("xes_importer")

    profiler = types.ModuleType("memory_profiler")
    profiler.memory_usage = _Unavailable("memory_profiler").__getattr__
    sys.modules["memory_profiler"] = profiler
    installed.append("memory_profiler")
    return installed


STUBBED = _stub_unused_imports()

_spec = importlib.util.spec_from_file_location("maue_module", UPSTREAM)
maue = importlib.util.module_from_spec(_spec)
sys.modules["maue_module"] = maue
_spec.loader.exec_module(maue)

SECONDS_PER_STEP = 600  # their compose_timestamp_scalability: one step per 10 minutes


def prepare(sequence: str, max_distance: int):
    """Binds the globals their __main__ binds, for a single one-sequence database."""
    index: dict[str, list[int]] = {}
    for position, event in enumerate(sequence):
        index.setdefault(event, []).append(position)
    maue.Nextlist = [index]
    maue.maxtime = max_distance * SECONDS_PER_STEP

    base = datetime(2015, 3, 16, 11, 32, 29)
    timestamps = [[base + timedelta(seconds=SECONDS_PER_STEP * i)
                   for i in range(len(sequence))]]
    return timestamps


def check(occurrences, sequence: str, pattern: str, max_distance: int, identifier: str):
    seen: set[int] = set()
    for occurrence in occurrences:
        if len(occurrence) != len(pattern):
            raise SystemExit(f"{identifier}: {occurrence} has {len(occurrence)} positions "
                             f"for a pattern of length {len(pattern)}")
        for a, b in zip(occurrence, occurrence[1:]):
            if b <= a:
                raise SystemExit(f"{identifier}: {occurrence} is not increasing")
            if b - a > max_distance:
                raise SystemExit(f"{identifier}: {occurrence} steps {b - a} > {max_distance}")
        spelled = "".join(sequence[p] for p in occurrence)
        if spelled != pattern:
            raise SystemExit(f"{identifier}: {occurrence} spells {spelled!r}, not {pattern!r}")
        if seen & set(occurrence):
            raise SystemExit(f"{identifier}: {occurrence} reuses a position, which contradicts "
                             f"the one-off condition their useflag is meant to enforce")
        seen |= set(occurrence)


def main() -> int:
    for line in sys.stdin:
        fields = line.split()
        if not fields:
            continue
        identifier, sequence, pattern, max_distance = (
            fields[0], fields[1], fields[2], int(fields[3]))

        timestamps = prepare(sequence, max_distance)
        candidate = maue.Candilist([[event] for event in pattern])

        occurrences = maue.newsup(timestamps, 0, candidate)
        occurrences = [list(o) for o in occurrences]
        check(occurrences, sequence, pattern, max_distance, identifier)

        if candidate.sup != len(occurrences):
            raise SystemExit(f"{identifier}: their sup counter says {candidate.sup} but the "
                             f"returned list holds {len(occurrences)} occurrences")

        rendered = ";".join(",".join(str(p) for p in o) for o in occurrences)
        print(f"{identifier} {len(occurrences)} {rendered}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
