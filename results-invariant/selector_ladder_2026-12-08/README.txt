Selector ladder (item B of the DMKD review ticket), run 2026-12-08, development machine.
Counts only; nothing here is a timing.

What it is
  RunSelectorLadder mines the exact top-500 pool with the position-disjoint window DP (rule 3), then
  scores every pooled pattern under: HAOP queue traversal with gap/span admission, greedy
  earliest-finish interval selection (rule 1), and exact weighted interval scheduling (rule 2).
  Thresholds: geometric between the pool cutoff and the best AU, 12 steps, the same as threshold-miss.
  Constraints: gap [0,2], span [2,8], pattern length <= 4, as the threshold table.
  Orderings checked on every pooled pattern (a violation aborts): queue <= window,
  interval-exact <= window, interval-greedy <= interval-exact.

Command (one per database; databases under datasets/ or datasets/nettree/):
  java -Xmx8g -cp core/target/classes iuauoosp.cli.RunSelectorLadder --sequences <db>.seq \
       --utilities <db>.util --dataset <name> --out results-invariant/selector_ladder_2026-12-08 \
       --pool 500 --thresholds 12
Summary (also the cross-check against the earlier threshold-miss runs, 22 pairs, 0 differ):
  python3 tools/summarize_selector_ladder.py results-invariant/selector_ladder_2026-12-08 \
       --check-against results-invariant/threshold-miss-queue-traversal_2026-09-25 \
                       results-invariant/threshold-miss-interval-earliest-finish_2026-09-27
