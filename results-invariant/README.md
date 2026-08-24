# Machine-invariant results

Counts and data properties only. Nothing here is a timing, so nothing here
depends on which machine produced it: the same code over the same data gives the
same numbers anywhere. That is why these runs were made on a development machine
rather than queued behind the measurement machine.

Timings live in `iuno-results/` and are only valid from the measurement machine.
Keeping the two trees apart is deliberate — a reader who opens this one cannot
quote a runtime from it, because there is none to quote.

## What is here

`two_class_2026-08-24-corrected/`
: The roughness figures. Supersedes the run below, whose tool had two faults.

`two_class_2026-08-24/`
: Does a cheap data statistic predict whether the exact selector can differ from
  greedy? Roughness, repeated-position rate, near-repeat rate and mean sequence
  length, measured over the nine databases of the study.

`j1_2026-08-24/`
: The same question over 121 generated probe databases spanning the ranges the
  nine leave empty. 106 measured, 14 refused by the pattern-enumeration cap, no
  pairs skipped in any run.

The answer was negative: each candidate separates on one sample and fails on
another, and the quantity that actually binds — how many occurrences of one
pattern fall inside one sequence — needs the scan rather than a data statistic.

## Reproducing

    python3 tools/measure_roughness_two_class.py <project-root>
    bash run.sh regime-probe <dataset>    # with IUOO_DATA_DIR set to the probe tree

`run_meta.json` in each directory records the command as it was typed at the
time. The path it names for the roughness tool is the path that was used then;
the tool has since moved to `tools/`, and the artifact is left as written rather
than edited, because what a run recorded is the point of recording it.
