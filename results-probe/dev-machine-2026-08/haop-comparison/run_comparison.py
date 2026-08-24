"""SC14 — HAOP-Miner as the baseline whose conflict relation matches ours.

Why this replaces the earlier baselines. NOSEP and HANP-Miner define non-overlap
**coordinate-wise** (NOSEP Definition 4): a position may serve two occurrences at
different pattern indices. This project defines it position-disjoint. Comparing
against them confounds a change of conflict relation with a change of objective.
HAOP-Miner is the one published method in this line whose conflict relation is
the same as ours — the one-off condition, ONP-Miner Definition 2, "if l_k = l'_j
then L and L' do not satisfy the one-off condition", which is
``pos(o) ∩ pos(o') = ∅``. So HAOP-Miner is the baseline that isolates the axis
this paper is actually about.

What is compared. Their support routine is ``common.no_que``, the Reverse filling
(Rf) heuristic, called unmodified through ``rf_probe.py``. Two questions, and
they have to be kept apart:

1. **Does Rf solve its own problem?** HAOP-Miner's measure is
   ``occnum × (Σ_j u(p_j))/|P|`` with a per-item utility table, so every
   occurrence of a pattern carries the same value and maximising their average
   utility *is* maximising the count. ``rf_count`` against ``opt_count`` answers
   it. A finding of "Rf is optimal" here is a result worth having, not a null:
   the same check on NOSEP returned 0/7200 disagreements and that is what makes
   the claim "prior work is correct for its own problem" defensible.

2. **What happens when positions carry quantities?** Then occurrences of one
   pattern stop being interchangeable and selection becomes a maximum-weight
   problem. ``rf_weight`` against ``opt_weight`` measures what a count-driven
   selector loses. This is the paper's contribution, measured against their code
   rather than against a description of it.

External utility is held at 1 for every item, so an occurrence's weight is the
sum of the quantities at its positions. That is deliberate: HAOP-Miner already
has per-item utility, so leaving it free would let a difference in external
utility masquerade as the internal-utility effect. Fixing it to 1 makes every
difference reported here attributable to internal utility alone.

No gap and no span constraint, on both sides. ``no_que`` scans the whole sequence
— the paper's self-adaptive gap — and it is not patchable. Running our side
constrained and theirs unconstrained would be the confound this whole scenario
exists to avoid.

The ``uniform`` quantity regime is the negative control. With every quantity
equal, weight is proportional to count, so any weight gap there would mean a bug
in this harness rather than an effect; the run asserts it is zero.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import platform
import random
import statistics
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
UPSTREAM = HERE.parents[1] / "third_party" / "haop"

ALPHABETS = [2, 4]
LENGTHS = [8, 12, 16]
PATTERN_LENGTHS = [2, 3]
# name -> (sigma of the underlying lognormal, target coefficient of variation)
REGIMES = {"uniform": 0.0, "low": 0.30, "high": 1.50}


def draw_quantities(rng: random.Random, length: int, regime: str) -> list[float]:
    if regime == "uniform":
        return [1.0] * length
    sigma = REGIMES[regime]
    return [round(rng.lognormvariate(0.0, sigma), 4) for _ in range(length)]


def draw_instance(rng: random.Random, alphabet: int, length: int,
                  pattern_length: int, regime: str, corpus: str | None = None):
    """A sequence, and a pattern read off a real position tuple inside it.

    Drawing the pattern from the alphabet instead would mostly produce candidates
    with no occurrence at all, which measures nothing; the same mistake was made
    once in table 1.4 and produced 0.00 occurrences on the large-alphabet sets.

    With ``corpus`` set, the sequence is a window cut from a real sequence rather
    than drawn letter by letter. Random letters are independent, and independence
    is exactly the property a heuristic that walks left to right is most likely to
    survive; a genome is not independent. The synthetic population alone could
    therefore only ever support a claim about random strings.
    """
    if corpus is not None:
        start = rng.randrange(0, len(corpus) - length)
        sequence = corpus[start:start + length]
    else:
        letters = [chr(ord("a") + i) for i in range(alphabet)]
        sequence = "".join(rng.choice(letters) for _ in range(length))
    positions = sorted(rng.sample(range(length), pattern_length))
    pattern = "".join(sequence[p] for p in positions)
    return sequence, pattern, draw_quantities(rng, length, regime)


def coefficient_of_variation(values: list[float]) -> float:
    mean = statistics.fmean(values)
    if mean == 0:
        return 0.0
    return statistics.pstdev(values) / mean


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=HERE.parent,
                        help="results directory in which to create the run")
    parser.add_argument("--replicates", type=int, default=60)
    parser.add_argument("--seed", type=int, default=20260809)
    parser.add_argument("--windows-from", nargs="*", type=Path, default=None,
                        help="real sequence files to cut windows from, one sequence "
                             "per line; when given, sequences are not drawn at random")
    args = parser.parse_args(argv)

    corpora: dict[str, str] = {}
    if args.windows_from:
        for path in args.windows_from:
            text = "".join(ch for ch in path.read_text() if ch.isalpha())
            if len(text) <= max(LENGTHS):
                raise SystemExit(f"{path} holds only {len(text)} letters, too short to "
                                 f"cut a window of {max(LENGTHS)} from")
            corpora[path.stem] = text

    rng = random.Random(args.seed)
    instances = []
    sources = list(corpora.items()) if corpora else [(None, None)]
    for source_name, corpus in sources:
        for alphabet in (["real"] if corpus else ALPHABETS):
            for length in LENGTHS:
                for pattern_length in PATTERN_LENGTHS:
                    for regime in REGIMES:
                        for replicate in range(args.replicates):
                            sequence, pattern, quantities = draw_instance(
                                rng, 0 if corpus else alphabet, length,
                                pattern_length, regime, corpus)
                            instances.append({
                                "id": f"i{len(instances):06d}",
                                "source": source_name or "synthetic",
                                "alphabet_size": len(set(sequence)) if corpus else alphabet,
                                "sequence_length": length,
                                "pattern_length": pattern_length,
                                "quantity_regime": regime,
                                "replicate": replicate,
                                "sequence": sequence,
                                "pattern": pattern,
                                "quantities": quantities,
                            })

    print(f"instances generated : {len(instances)}")

    rf_input = "".join(f"{i['id']} {i['sequence']} {i['pattern']}\n" for i in instances)
    rf_run = subprocess.run([sys.executable, str(HERE / "rf_probe.py")],
                            input=rf_input, capture_output=True, text=True)
    if rf_run.returncode != 0:
        print(rf_run.stdout, file=sys.stderr)
        print(rf_run.stderr, file=sys.stderr)
        raise SystemExit("rf_probe.py failed; see above")

    rf = {}
    for line in rf_run.stdout.splitlines():
        fields = line.split()
        identifier, count = fields[0], int(fields[1])
        chosen = []
        if len(fields) > 2 and fields[2]:
            chosen = [[int(p) for p in tup.split(",")] for tup in fields[2].split(";")]
        rf[identifier] = (count, chosen)

    exact_input = "".join(
        f"{i['id']} {i['sequence']} {i['pattern']} "
        f"{','.join(str(q) for q in i['quantities'])}\n" for i in instances)
    exact_run = subprocess.run(["java", "-cp", str(HERE), "HaopExact"],
                               input=exact_input, capture_output=True, text=True)
    if exact_run.returncode != 0:
        print(exact_run.stdout, file=sys.stderr)
        print(exact_run.stderr, file=sys.stderr)
        raise SystemExit("HaopExact failed; see above")

    exact = {}
    for line in exact_run.stdout.splitlines():
        fields = line.split()
        exact[fields[0]] = fields[1:]

    rows = []
    unsolved = 0
    for instance in instances:
        identifier = instance["id"]
        rf_count, rf_chosen = rf[identifier]
        occurrences, opt_count, opt_weight, opt_tied, states = exact[identifier]
        if opt_count == "UNSOLVED":
            unsolved += 1
            continue

        quantities = instance["quantities"]
        rf_weight = sum(quantities[p] for occurrence in rf_chosen for p in occurrence)
        opt_count = int(opt_count)
        opt_weight = float(opt_weight)
        opt_tied = float(opt_tied)

        if rf_count > opt_count:
            raise SystemExit(
                f"{identifier}: Rf reported {rf_count} one-off occurrences but the exact "
                f"maximum is {opt_count}. A heuristic cannot beat the optimum of the same "
                f"problem, so either the oracle or the reading of Rf's queues is wrong. "
                f"sequence={instance['sequence']} pattern={instance['pattern']}")

        rows.append({
            "instance_id": identifier,
            "source": instance["source"],
            "alphabet_size": instance["alphabet_size"],
            "sequence_length": instance["sequence_length"],
            "pattern_length": instance["pattern_length"],
            "quantity_regime": instance["quantity_regime"],
            "quantity_cv": round(coefficient_of_variation(quantities), 4),
            "sequence": instance["sequence"],
            "pattern": instance["pattern"],
            "occurrences_enumerated": int(occurrences),
            "rf_count": rf_count,
            "opt_count": opt_count,
            "count_agrees": rf_count == opt_count,
            "rf_weight": round(rf_weight, 6),
            "opt_weight": round(opt_weight, 6),
            "opt_weight_among_max_count": round(opt_tied, 6),
            "weight_relative_loss": round((opt_weight - rf_weight) / opt_weight, 6)
                                    if opt_weight > 0 else 0.0,
            "weight_optimum_needs_fewer_occurrences": opt_weight > opt_tied + 1e-9,
            "exact_states": int(states),
            "machine_invariant": True,
        })

    if unsolved:
        print(f"UNSOLVED instances  : {unsolved} (excluded; the oracle hit its state budget)")

    # Negative control. Equal quantities make weight proportional to count, so a
    # weight loss on a count-optimal selection would be a defect in this harness.
    control = [r for r in rows if r["quantity_regime"] == "uniform" and r["count_agrees"]]
    bad = [r for r in control if r["weight_relative_loss"] > 1e-9]
    if bad:
        raise SystemExit(
            f"Negative control failed: {len(bad)} of {len(control)} uniform-quantity "
            f"instances show a weight loss where Rf already matched the optimal count. "
            f"With all quantities equal that is impossible; fix the harness before "
            f"reading any other number. First: {bad[0]}")
    print(f"negative control    : {len(control)} uniform instances, 0 spurious weight loss")

    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S-%f")[:-3]
    run_id = f"SC14_{stamp}"
    run_directory = Path(args.out) / run_id
    run_directory.mkdir(parents=True, exist_ok=True)

    written = run_directory / "raw_results.csv"
    with written.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    # Read back before declaring success: this tree sits on a Google Drive mount
    # that has twice accepted a write and left a zero-byte file.
    if written.stat().st_size == 0:
        raise SystemExit(f"{written} reads back empty; write to local disk and copy it in")

    (run_directory / "run_meta.json").write_text(json.dumps({
        "run_id": run_id,
        "scenario": "SC14",
        "measures": "Rf (HAOP-Miner common.no_que, unmodified) against the exact one-off "
                    "optimum, on count and on internal-utility weight; machine-invariant",
        "baseline": "HAOP-Miner (Wu, Lei, Li, Guo, Wu 2021), wuc567/Pattern-Mining",
        "conflict_relation": "one-off / position-disjoint on both sides (ONP-Miner Definition 2)",
        "constraints": "no gap bound, no span bound — HAOP-Miner's own setting, not patchable",
        "external_utility": "1 for every item, so weight is the internal utility alone",
        "upstream_sha256": {p.name: sha256_of(p) for p in sorted(UPSTREAM.glob("*.py"))},
        "sequence_source": ({p.name: sha256_of(p) for p in sorted(args.windows_from)}
                            if args.windows_from else "synthetic, drawn letter by letter"),
        "instances_generated": len(instances),
        "instances_reported": len(rows),
        "instances_unsolved": unsolved,
        "seed": args.seed,
        "python_version": platform.python_version(),
        "os_name": platform.system(),
        "started_at": datetime.now(timezone.utc).isoformat(),
    }, indent=2, ensure_ascii=False))

    summarise(rows)
    print(f"run_id={run_id}")
    print(f"raw_results={written}")
    return 0


def summarise(rows: list[dict]) -> None:
    total = len(rows)
    count_disagreements = [r for r in rows if not r["count_agrees"]]
    print()
    print(f"instances reported  : {total}")
    print(f"Rf vs exact COUNT   : {len(count_disagreements)} disagreements "
          f"({100.0 * len(count_disagreements) / total:.2f}%)")

    print()
    print(f"{'regime':<9} {'n':>5} {'count_ok':>9} {'weight_loss_med':>16} "
          f"{'weight_loss_max':>16} {'lost_any':>9}")
    for regime in REGIMES:
        subset = [r for r in rows if r["quantity_regime"] == regime]
        if not subset:
            continue
        losses = [r["weight_relative_loss"] for r in subset]
        lost = [r for r in subset if r["weight_relative_loss"] > 1e-9]
        agreed = sum(1 for r in subset if r["count_agrees"])
        print(f"{regime:<9} {len(subset):>5} {agreed:>9} "
              f"{statistics.median(losses):>16.4f} {max(losses):>16.4f} "
              f"{100.0 * len(lost) / len(subset):>8.1f}%")

    sources = sorted({r["source"] for r in rows})
    if sources != ["synthetic"]:
        print()
        print(f"{'source':<16} {'n':>5} {'count_disagree':>15} {'m=3 disagree':>14}")
        for source in sources:
            subset = [r for r in rows if r["source"] == source]
            bad = [r for r in subset if not r["count_agrees"]]
            deep = [r for r in subset if r["pattern_length"] == 3]
            deep_bad = [r for r in deep if not r["count_agrees"]]
            print(f"{source:<16} {len(subset):>5} {len(bad):>15} "
                  f"{f'{len(deep_bad)}/{len(deep)}':>14}")

    # The existence-versus-selection split, the same decomposition SC4 uses.
    needs_fewer = [r for r in rows if r["weight_optimum_needs_fewer_occurrences"]]
    print()
    print(f"weight optimum outside the maximum-cardinality class: "
          f"{len(needs_fewer)}/{total}")

    # Only instances where Rf already got the count right isolate the selection
    # effect: where it got the count wrong, the loss mixes both causes.
    isolated = [r for r in rows if r["count_agrees"] and r["quantity_regime"] != "uniform"]
    if isolated:
        losses = [r["weight_relative_loss"] for r in isolated]
        lost = [r for r in isolated if r["weight_relative_loss"] > 1e-9]
        print(f"selection effect alone (Rf count already optimal, non-uniform quantities): "
              f"n={len(isolated)}, loses weight in {len(lost)} "
              f"({100.0 * len(lost) / len(isolated):.1f}%), "
              f"median loss {statistics.median(losses):.4f}, max {max(losses):.4f}")


if __name__ == "__main__":
    raise SystemExit(main())
