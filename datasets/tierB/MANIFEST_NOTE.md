# Why the manifest was re-issued -- 2026-08-24

The manifest dated **2026-08-08** reported **2 of 15 entries with a wrong hash**:
`Yoochoose.report.json` and `OnlineRetail.report.json`.

## What could be traced

- Both files were modified on **2026-08-14 12:55**, six days after the manifest
  was written.
- They carry three fields -- `quantity_protocol`, `quantity_protocol_evidence`,
  `quantity_protocol_limit` -- that the tool which writes these reports,
  `tools/spmf_to_internal.py`, **does not emit**. It writes `source_sha256`,
  `tie_break`, `multi_item_ratio` and `exact_split_ratio` only. So those three
  fields were **added afterwards**, by a pass recording provenance.
- The three `.report.json` files of the **variants** (`file/`, `item-desc/`,
  `utility-desc/`) all **match their hashes** -- exactly the files that pass would
  not have touched.
- **All ten `.seq` and `.util` files match.** The data did not change; what
  changed were two files that describe it.

## What could not be traced, stated plainly

The content of those two files **before** 2026-08-14 is **not recoverable**: a
manifest keeps a hash and not the content, the upstream source named in the
report is no longer at the path it records, so the report cannot be regenerated
and compared, and the edit was never written into any log.

So what can be said is: **only two descriptive files changed, and the data did
not**. What **cannot** be said is whether those three added fields were the only
change.

## The new manifest

Re-issued on 2026-08-24 over every `.seq`, `.util` and `.report.json`; the old one
covered 10 of 16 data files. The old manifest is kept as
`manifest.sha256.2026-08-08` rather than deleted, so the discrepancy stays
readable.

# Five report hashes re-issued -- 2026-09-25

Five `.report.json` files recorded their input as an absolute path into a
temporary working directory of another project's session (IU-AUNOSP). That
directory has since been deleted. The path prefix was replaced by the literal
`<scratch>`; nothing else in the files changed, which the diff of that commit
shows line by line.

| manifest | entries re-issued | after |
|---|---|---|
| `tierB/manifest.sha256` | `OnlineRetail.report.json` in the root, `file/`, `item-desc/`, `utility-desc/` | 24 / 24 OK |
| `uci/manifest.sha256` | `OnlineRetailQty.report.json` | 3 / 3 OK |

**No `.seq` or `.util` file changed**, and their hashes are untouched. The
previous manifest is not kept as a dated copy this time: the change is a single
known substitution, and the old hashes remain in git history.

**What this does not fix.** The upstream files these reports name are gone, so
the reports cannot be regenerated from their recorded source. The `.seq` and
`.util` files remain verifiable by hash; how they were built from the raw source
is not reproducible from this repository alone.
