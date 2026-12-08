State space of the exact window program inside the full miner (item D), run 2026-12-08, development machine.
Counts only: nothing here is a time or a heap reading, so nothing depends on the machine.

RunWindowStates attaches the window program's own observer to the miner (k = 20, gap [0,2], span minimum 2,
selector WINDOW_DP, default flags) and records per setting: windows, largest tracked-position count b,
windows with b exactly at the cap (24), states allocated (sum of 2^b), live states (reachable values),
the arithmetic table size of the largest window (12 bytes per state), and the miner's counters.
The window program refuses b > 24; the miner does not catch it, so the run ends and is recorded as
CAP_EXCEEDED with the tracked count and position that triggered it. A deterministic work budget of 2e9
allocated states stops runs that would take hours; it is a count, so the status WORK_BUDGET_EXCEEDED does
not depend on the machine.

Command (one per database; databases under datasets/ or datasets/nettree/):
  java -Xmx8g -cp core/target/classes iuauoosp.cli.RunWindowStates --sequences <db>.seq --utilities <db>.util \
       --dataset <name> --out results-invariant/window_states_2026-12-08
  (defaults: --span-max-values 4,6,8,10,12,14,16,20,24,28 at length 4; --length-values 2,3,5,6 at span 8)
Summary (invariant part only; the measured join prints to the screen):
  python3 tools/summarize_window_states.py results-invariant/window_states_2026-12-08

Note: the FIFA and Retail-Q rows come from a second run of the same command into a scratch directory and were
copied here byte for byte, because the first run's write to the Drive mount read back empty.
