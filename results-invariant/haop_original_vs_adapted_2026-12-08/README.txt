HAOP queue traversal, original versus adapted (item B), run 2026-12-08, development machine.
Counts only.

The published routine has no gap and no span constraint. With --unbounded true the constraints are
gap [0,L], span [2,L] with L the longest retained sequence, so none removes an occurrence; the
queue traversal is then the published routine (the unit test QueueTraversalSelectorTest compares it
with the upstream routine when unconstrained). The exact selector is run under the same constraints.
The exact selector is exponential in the span, so only sequences of at most 16 items are kept
(--max-sequence-length 16). Databases with no such sequences (SIGN has none, the genomic databases
are one long sequence) are not run in this setting. The adapted rows are the same retained
sequences under gap [0,2], span [2,8]. They are therefore NOT the rows of the threshold table,
which uses all sequences.

Command: java -Xmx8g -cp core/target/classes iuauoosp.cli.RunSelectorLadder --sequences <db>.seq \
  --utilities <db>.util --dataset <name> --out results-invariant/haop_original_vs_adapted_2026-12-08 \
  --pool 500 --thresholds 12 --max-sequence-length 16 --unbounded <true|false>
Summary: python3 tools/summarize_selector_ladder.py results-invariant/haop_original_vs_adapted_2026-12-08
