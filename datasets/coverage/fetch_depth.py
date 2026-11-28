# SPDX-License-Identifier: MIT
"""Pull per-base coverage for wuhCor1 (= NC_045512.2) out of the UCSC bigWig API.

The API returns run-length intervals, not one row per base, so positions the
track never covers simply do not appear.  Those are recorded as depth 0 rather
than dropped: a position with no read over it is a measured zero, and silently
omitting it would shorten the sequence and break alignment with COV.seq.
"""
import json, sys, urllib.request

TRACK = sys.argv[1] if len(sys.argv) > 1 else "kimIvtCov"
LENGTH = 29903
CHUNK = 5000

depth = [0] * LENGTH
covered = 0
for begin in range(0, LENGTH, CHUNK):
    stop = min(begin + CHUNK, LENGTH)
    url = (f"https://api.genome.ucsc.edu/getData/track?genome=wuhCor1;track={TRACK}"
           f";chrom=NC_045512v2;start={begin};end={stop}")
    with urllib.request.urlopen(url, timeout=120) as handle:
        payload = json.load(handle)
    rows = payload.get(TRACK)
    if rows is None:
        raise SystemExit(f"track {TRACK} returned no rows; keys = {list(payload)}")
    for row in rows:
        for position in range(max(row["start"], begin), min(row["end"], stop)):
            depth[position] = row["value"]
            covered += 1
    print(f"  {begin:6d}-{stop:6d}  {len(rows):6d} intervals", flush=True)

with open(f"genome/{TRACK}.depth", "w") as out:
    out.write("\n".join(str(v) for v in depth) + "\n")
print(f"wrote genome/{TRACK}.depth  ({LENGTH} positions, {covered} covered, "
      f"{LENGTH - covered} zero)")
