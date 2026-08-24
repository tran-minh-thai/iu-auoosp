# Probe results

Runs made while writing and testing the code, on a development machine. Nothing
here is an experiment, and no number here may enter the paper.

## `dev-machine-2026-08/`

563 run directories carried in from outside the repository on 2026-08-24. Every
one of the 1053 runs whose metadata could be read reports a Mac as the host, at a
6 GB or 8 GB heap. **None came from the measurement machine.** That is the whole
classification: these are probes, whatever their file names suggest.

They break one rule of this tree and it is better said than hidden: **the files
carry timing columns.** The tree is meant to have a schema without them, so that a
runtime cannot be quoted from here even by accident. These artifacts were written
before that rule existed, and rewriting them would destroy what they record. So
the guard is stated instead:

- a duration read from this directory is a **development-machine duration**, which
  the project's own rules classify as a probe and never as a measurement;
- the manuscript cites none of these directories, and that was checked, not
  assumed;
- the names here do not collide with `iuno-results/` -- the two sets are disjoint,
  so nothing here can be mistaken for a measurement run by name.

What they are good for is what probes are good for: deciding whether something was
worth implementing, and recording what was tried. Several internal documents cite
them for exactly that.
