# Where each table comes from, and how to rebuild it

## Code and data

- **Code.** Every stored run records `git_commit` in its `run_meta.json`. The history was rewritten
  twice before publication, so older ids are mapped to the current ones by `COMMIT_MAP.tsv`
  (old id, new id, subject); the table below shows the current ids. Runs on the measurement
  machine also record `git_tree` (`clean` or `MODIFIED`) and `code_sha256`, the hash of the compiled
  classes. A run recorded as modified came from a working tree that differs from its commit; for
  those runs `code_sha256` is the identification of the code, not the commit.
- **Build gap.** Commits made before 2026-11-28 reference a third-party class that the public
  history does not contain (`MauePort`, see `third_party/maue/NOTICE.md`), so `RunExternalBaseline`
  does not compile at those commits. Building an older commit requires removing that one runner, and
  the class hash then no longer equals the recorded `code_sha256`. The measured code is therefore
  identified by commit and by source, not by reproducing the recorded class hash.
- **Data.** Every database comes from the release `v1.2.1-measured-quantity` of
  `tran-minh-thai/huspm-datasets` (public; checked from an unauthenticated client on 2026-12-09):
  archive `huspm-datasets-v1.2.1-measured-quantity.tar.gz`, SHA-256
  `f397dfaaa7f96d5504eab14dd0c5cd5cedee682448ef09189cfb6c353baba88c`, 18 files, all matching the
  release manifest, which is byte-identical to `datasets/MANIFEST.sha256`. `bash datasets/pull.sh`
  downloads it, verifies it against that manifest and converts it to the internal format.
  The genomic and Online Retail quantity databases are committed under `datasets/nettree/`,
  `datasets/uci/` and `datasets/tierB/` with their own `manifest.sha256`.
- **Index.** `RESULTS_INDEX.tsv` has one row per stored run; `python3 tools/inventory_results.py`
  checks the three result trees (all checks pass at the commit that added this file).

## One command per table

Each command runs one database; loop over the databases of the table. Results go to the tree named by
`IUOO_RESULTS_DIR` (the measurement machine) or to `results-probe/` (counters only). The tables of the
paper are then generated from the trees by the paper-side generator, never typed by hand.
The report below is produced by `python3 tools/paper_table_sources.py --out ...`; the tool exits
non-zero when a scenario is unregistered, a table has no stored run, a recorded commit does not
resolve, or a timed run records no commit.

| table | scenario | command | tree | runs | commits (current history) | working tree | data hashes |
|---|---|---|---|---:|---|---|---:|
| Databases | `dataset-profile` | `bash run.sh dataset-profile <database>` | results-invariant | 44 | d6cae35851 x33, 2f3e052a99 x9, 7a6b0ee91f x2 | clean x2, modified x42 | 11 |
| Position conflicts and value loss of greedy selection | `regime-probe` | `bash run.sh regime-probe <database>` | results-invariant | 154 | aecfb33b33 x106, a17cc65ea2 x14, dbf994f585 x8, 59b6451c81 x8, 3016609933 x8, aa053015b0 x5, 4056bc80ec x2, 7a6b0ee91f x2, 04eb9e0048 x1 | clean x127, modified x27 | 117 |
| Exact selector against exhaustive search | `correctness` | `bash run.sh correctness` | results-invariant | 2 | 3f917e02ab x1, 73ff527e69 x1 | clean x2 | 0 |
| Patterns missed by two selectors from prior work | `threshold-miss` | `bash run.sh threshold-miss <database> [--selector ...]` | results-invariant | 33 | 629c2292a9 x22, c2374dbf7a x11 | clean x33 | 11 |
| Exact selector and traversal: time and memory at the reference point | `traversal-baseline` | `bash run.sh traversal-baseline <database>` | iuno-results | 16 | e241cb4e72 x11, 439e9284ce x5 | clean x16 | 11 |
| Time ratio when one optimisation is disabled | `ablation` | `bash run.sh ablation <database>` | iuno-results | 64 | 20ff836fd6 x20, a40bfb5b6c x9, d5745cbfb2 x7, 8fd13def4a x6, a95540eb2d x6, 89305ac338 x4, 87b9f2af37 x2, 2c03b582e1 x1, 4056bc80ec x1, eebf31d69e x1, none recorded x7 | clean x9, modified x55 | 25 |
| Coverage and errors of the rank-invariance criterion | `ranking-invariance` | `bash run.sh ranking-invariance <database>` | iuno-results | 8 | d5745cbfb2 x8 | modified x8 | 8 |
| Where the time goes | `phase-breakdown` | `bash run.sh phase-breakdown <database>` | iuno-results | 8 | d5745cbfb2 x8 | modified x8 | 8 |

Notes on the table above. A "modified" working tree is common in the earliest timed runs; the three
newest timed scenarios (`traversal-baseline`) are all clean. Seven ablation runs in the tree
`GAUPC-20260815` record no commit; none of them supplies a cell of the published tables, which read
their ablation cells from the trees listed in `paper/tools/sinh_lai.sh`.
