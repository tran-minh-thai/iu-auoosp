# MAUE-Miner Java port — terms of use

`core/src/main/java/iuauoosp/baseline/MauePort.java` is **their algorithm in our
language**. It exists for one reason: there is no other way to obtain a valid timing
comparison. The original is Python, so timing it against a JVM miner measures the
**language gap**, not the algorithms. The only Java baseline otherwise available
solves a different problem and exhausts the heap at sequence lengths above 120.

## Three things this port must NOT be used for

1. **Not** for any claim about semantics. Every statement about *what their measure
   returns* must come from running **their Python code** on **their data**. A port
   cannot settle a question about the original: when the two disagree, a porting bug
   is indistinguishable from a real difference.
2. **Not** before it passes the equivalence gate below.
3. **Not** after any optimisation. Any performance difference we introduce turns the
   comparison into one between two implementations rather than two algorithms.

## Equivalence gate

The port must reproduce the original's output exactly on all seven datasets shipped
with MAUE-Miner (SDB1-SDB7), under the configuration the original ships with. Run:

    java -cp core/target/classes iuauoosp.cli.RunExternalBaseline \
      --baseline maue-java --verify-only \
      --maue-sequences <path>/SDB6.txt --maue-utilities <path>/SDB6_NoExt.txt

Status: the gate passes on 7/7 datasets.

## Faithfulness notes

Three details of the original are reproduced deliberately and must not be "fixed":

- Timestamps are synthetic, advancing 10 minutes per position, so the shipped
  `maxtime` of 10800 corresponds to 18 positions.
- The database reconstruction scans in reverse, with the remaining-utility and
  remaining-maximum-utility values exclusive of the current position.
- Support backtracking reads the last element of the utility-sum array into the
  running maximum before popping it.

## Licence status

MAUE-Miner is published in <https://github.com/wuc567/Pattern-Mining>, which
carries no licence (GitHub reports none). This port is a derived work of that
code, so the MIT licence of this repository does **not** extend to
`MauePort.java`. Before this repository is made public, either obtain the authors'
permission or remove the port.

## Attribution

MAUE-Miner is the work of its original authors; this port claims no authorship of the
algorithm. Cite the original publication, not this file, for the method itself.
