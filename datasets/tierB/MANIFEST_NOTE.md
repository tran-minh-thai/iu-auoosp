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
