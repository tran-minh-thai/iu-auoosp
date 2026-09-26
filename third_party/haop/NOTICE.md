# HAOP-Miner support routine: excerpt and terms

`rf_probe.py` runs HAOP-Miner's support routine `common.no_que` one instance at a
time, and carries a copy of that routine, `no_que_traced`, so the occurrences it
chose can be read. The copy is the reference behind the fixture
`core/src/test/resources/queue_traversal_no_que.tsv`, which
`tools/make_queue_traversal_fixture.py` generates from it and
`QueueTraversalSelectorTest` checks the Java port against.

## Where it comes from

- Repository: <https://github.com/wuc567/Pattern-Mining>, file
  `HAOP-Miner/Python/common.py`.
- Pinned at commit `0b3d4e51565abc1aff70c1c39f47785ad5c0d480` (2022-11-25), the
  last commit that changed that file; blob `8917323ab4ed75e4d00b616ac11b1e88e85c1287`.
- `no_que_traced` carries the statements of `no_que` unchanged apart from
  whitespace, with two changes: the final loop that clears the queues is removed,
  and the queues are returned alongside the count.

Their `common.py` itself is not included. To run `rf_probe.py`, place that file,
at the commit above, next to it.

## Licence status

The upstream repository publishes no licence (GitHub reports none). The MIT
licence of this repository does **not** extend to the excerpt of `no_que` in
`rf_probe.py`; that excerpt remains the work of its authors. Before this
repository is made public, either obtain the authors' permission or replace the
excerpt by a step that fetches `common.py` at the pinned commit and applies the
two changes above.
