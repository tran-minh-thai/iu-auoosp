# SPDX-License-Identifier: MIT
"""Runs HAOP-Miner's Rf support routine on one (sequence, pattern) at a time.

Their support routine is ``common.no_que``, published at
``wuc567/Pattern-Mining/HAOP-Miner/Python/common.py``. Their file is not in this
repository (see ``NOTICE.md`` next to this file); place it next to this probe, or
point ``HAOP_UPSTREAM`` at its directory, and it is imported and called **unmodified**: the number this probe reports
as ``rf_count`` is produced by their code, not by a reimplementation of it.

``no_que`` returns only a count, and the comparison needs to know *which*
occurrences Rf chose so their internal utility can be summed. Their routine fills
one list ``que_pan`` per pattern index and, before returning, empties the slots by
assigning each a fresh list (``link_pan[k].que_pan = []``). The lists it filled are
therefore still intact: this probe keeps a reference to each slot's list before the
call and reads them afterwards. No line of their code is copied or changed. If a
later version of their file empties the lists in place instead, the held lists come
back empty while the count is positive, and the probe stops rather than report an
empty selection.

Input, one instance per line on stdin::

    <instance_id> <sequence> <pattern>

Output, one line per instance::

    <instance_id> <rf_count> <p0,p1,...;p0,p1,...;...>

where the third field lists the selected occurrences, each a comma-separated
tuple of 0-based positions, separated by semicolons (empty when none).

Reconstructing the occurrences from the queues. ``no_que`` fills one queue per
pattern index and admits a position into slot ``m`` only while that slot is
strictly shorter than slot ``m-1``, so the queues stay in non-increasing length
order and the i-th entries of the slots form the i-th occurrence. The first
``rf_count`` of those tuples are the completed ones. Each tuple is checked to be
strictly increasing and to spell the pattern before it is emitted; anything else
means the reading is wrong rather than the algorithm, and the probe stops.
"""

from __future__ import annotations

import os
import sys
from pathlib import Path

# Where their common.py is: next to this probe by default, or the directory named by
# HAOP_UPSTREAM (for example the working directory of tools/fetch_baselines.py).
UPSTREAM = Path(os.environ.get("HAOP_UPSTREAM") or Path(__file__).resolve().parent)
sys.path.insert(0, str(UPSTREAM))

from common import Creat_ptn, no_que  # noqa: E402  (their file, placed here, unmodified)


def run_no_que(sequence: str, pattern: str):
    """(count, queues): their ``no_que`` called unmodified, with the slot lists it filled."""
    link_pan = Creat_ptn(pattern)
    held = [slot.que_pan for slot in link_pan]
    count = no_que(sequence, link_pan, len(pattern))
    if count > 0 and not all(held):
        raise SystemExit(
            f"no_que returned {count} on {sequence!r} / {pattern!r} but left its slot lists "
            f"empty: their file at {UPSTREAM / 'common.py'} no longer clears the slots by "
            f"reassignment, so the occurrences cannot be read this way."
        )
    return count, [list(q) for q in held]


def selected_occurrences(pattern: str, sequence: str, queues: list, count: int) -> list:
    occurrences = []
    for i in range(count):
        tuple_ = [queue[i] for queue in queues]
        if any(tuple_[j] >= tuple_[j + 1] for j in range(len(tuple_) - 1)):
            raise SystemExit(
                f"Queue reading produced a non-increasing tuple {tuple_} for pattern "
                f"{pattern!r} in {sequence!r}. The slot-queue pairing assumed here does "
                f"not hold for this instance; fix the reading before trusting any weight."
            )
        spelled = "".join(sequence[p] for p in tuple_)
        if spelled != pattern:
            raise SystemExit(
                f"Queue reading produced {spelled!r} where pattern {pattern!r} was expected "
                f"at positions {tuple_} in {sequence!r}."
            )
        occurrences.append(tuple_)
    flat = [p for occurrence in occurrences for p in occurrence]
    if len(set(flat)) != len(flat):
        raise SystemExit(
            f"Reconstructed occurrences share a position for pattern {pattern!r} in "
            f"{sequence!r}: {occurrences}. That contradicts the one-off condition and "
            f"means the reading is wrong."
        )
    return occurrences


def main() -> int:
    for line in sys.stdin:
        fields = line.split()
        if not fields:
            continue
        instance_id, sequence, pattern = fields[0], fields[1], fields[2]

        upstream_count, queues = run_no_que(sequence, pattern)

        occurrences = selected_occurrences(pattern, sequence, queues, upstream_count)
        rendered = ";".join(",".join(str(p) for p in o) for o in occurrences)
        print(f"{instance_id} {upstream_count} {rendered}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
