# Published results

One tree per campaign, named by the time it was published. What each one is:

| tree | machine | runs | what it holds |
|---|---|---:|---|
| `GAUPC-20260815` | i5-14400F, JDK 21.0.12 | 34 | retail and SPMF databases; `ONLINE_RETAIL_II_QTY` is the only one with measured quantities, the other four share one generator |
| `20260816-111642` | i5-14400F, JDK 21.0.12 | 30 | the genomic databases plus `ONLINE_RETAIL_II_QTY`, twelve ablation arms |
| `20260816-110610` | i5-14400F, JDK 21.0.12 | 4 | the two ablation arms the twelve leave out, `patternjoin` and `reachable-extensions`, on the genomic databases only |

Read a tree with:

    python3 tools/analyze_suite.py iuno-results/<tree>

## What is not here, and why

`GAUPC-20260815` used to carry `dry-run/` and `preflight/` subtrees. They were
setup probes from a **different machine** — a laptop, not the measurement machine
— and they sat inside a results tree where any reader, or any tool walking the
directory, would take them for part of the campaign. They were removed rather
than relabelled: a probe that has to be recognised by its directory name will
eventually be read by something that does not look.

Two ablation arms are missing from `20260816-111642` by choice, and the artifacts
say so: `arms_skipped` names them in every `run_meta.json`. They are measured
separately in `20260816-110610`, where `patternjoin=off` costs 26.17x on
`COV_ivtcov` and did not finish at all on the large-alphabet database.

`external-baseline` is recorded as `skipped` in `20260816-111642`: the run needs
`datasets/upstream/maue/SDB6.txt`, which `datasets/fetch_upstream.sh` fetches and
which was not present.

## One row is superseded and must not be quoted

`GAUPC-20260815` holds an `external-baseline` run that was started by hand rather
than through the suite, before the suite could run that experiment correctly. It
reports 91.60 ms where three later runs of the same comparison report 67.28,
70.12 and 70.81, and its standard deviation is 16% of its mean against 4% to 6%
for the others. Use one of the later runs.

The three later runs are 5.0% apart, which is the run-to-run spread of this
measurement on this machine and the figure to compare any new number against.
Two of them were produced by different builds, so that spread already includes
whatever a rebuild contributes.
