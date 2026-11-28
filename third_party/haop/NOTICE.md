# HAOP-Miner support routine: how it is used

`rf_probe.py` runs HAOP-Miner's support routine `common.no_que` one instance at a
time and reads which occurrences it chose. `tools/make_queue_traversal_fixture.py`
uses it to generate the fixture `core/src/test/resources/queue_traversal_no_que.tsv`,
which `QueueTraversalSelectorTest` checks the Java queue traversal against.

## Where it comes from

- Repository: <https://github.com/wuc567/Pattern-Mining>, file
  `HAOP-Miner/Python/common.py`.
- Pinned at commit `0b3d4e51565abc1aff70c1c39f47785ad5c0d480` (2022-11-25), the
  last commit that changed that file; blob `8917323ab4ed75e4d00b616ac11b1e88e85c1287`.

## Nothing of theirs is in this repository

The upstream repository publishes no licence, so neither their file nor any part of
it is included here. `rf_probe.py` imports their `common.py` and calls `no_que`
unmodified: the routine empties its slots by assigning each a fresh list, so the
lists it filled are kept by reference before the call and read afterwards. The
fixture holds outputs of their routine on generated instances, not their code.

To regenerate the fixture, fetch their file (`python3 tools/fetch_baselines.py`
downloads `HAOP-Miner/Python`) and run

    python3 tools/make_queue_traversal_fixture.py --check --upstream <directory of common.py>

The tool refuses a `common.py` whose blob id differs from the pinned one.
