# Superseded by `two_class_2026-08-24-corrected/`

The roughness figures in `roughness_two_class.txt` were produced by a tool with
two faults, and are wrong. They are kept because a number that was quoted should
stay readable, not because they should be used.

**What was wrong.** The tool dropped the last window of every sequence, and it
skipped sequences shorter than the window rather than narrowing the window to
`min(span, length)`. The reference is
`ExactSelectionPolicy.localRoughness(database, span)` -- the function that decides
in `assess()` whether exact selection is needed -- and the corrected tool now
reproduces the manuscript column on all nine databases.

**What it cost.** The first fault is invisible on long sequences, which is why
four databases still agreed to four decimals and the fault survived. The second
fault dominates on databases of short sequences: one database has 3.52% of its
sequences longer than the window, so the figure reported there described its
longest few percent rather than the database.

**What did not change.** The conclusion drawn from these numbers still holds.
Roughness still separates the two groups and still does so in the direction
opposite to the data catalogue, which is why it is not used as a predictor. The
gap between the groups narrows to less than half of what the faulty run showed.

The other files in this directory do not use roughness and are unaffected.
