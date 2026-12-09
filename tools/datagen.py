# SPDX-License-Identifier: MIT
"""Data generation: Tier D synthetic sequences and Tier C utility assignment.

Determinism rules, both learned the hard way and both enforced here:

* the random stream is seeded **per output file**, never once per batch. With a
  shared stream a file's bytes depend on which other files were generated
  alongside it and in what order, which makes a checksum manifest meaningless;
* generation is independent of the run context, so regenerating a year later
  reproduces the same bytes.

``verify_determinism`` checks both by generating one file alone and inside a
batch and comparing checksums.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, asdict
from pathlib import Path

import numpy as np

# Assignment ranges used by the quantitative utility-mining literature, kept so
# that Tier C results stay comparable with published work.
INTERNAL_UTILITY_RANGE = (1, 5)
EXTERNAL_UTILITY_RANGE = (1, 1000)


@dataclass(frozen=True)
class SyntheticSpec:
    """The four knobs of the Tier D generator.

    ``cv_q`` is the one that matters most: it moves the model continuously from
    the degenerate external-only case (cv_q = 0, every occurrence of a pattern
    worth the same) to strongly heterogeneous occurrences. The curve of
    selection gap against this knob is what demonstrates the mechanism when real
    data happens not to.
    """

    name: str
    sequence_count: int
    sequence_length: int
    alphabet_size: int
    cv_q: float
    repeat_bias: float = 0.0  # raises item repetition, which raises occurrence conflict
    external_utility_skew: str = "uniform"  # uniform | lognormal | zipf

    def as_protocol_row(self) -> dict:
        return asdict(self)


def _stream_for(file_name: str, master_seed: int) -> np.random.Generator:
    """Derives an independent stream from the file name, not from batch position."""
    digest = hashlib.sha256(f"{master_seed}:{file_name}".encode()).digest()
    return np.random.default_rng(int.from_bytes(digest[:8], "big"))


def generate_synthetic(spec: SyntheticSpec, out_dir: Path, master_seed: int = 20260807) -> tuple[Path, Path]:
    """Writes ``<name>.seq`` and ``<name>.util`` for one Tier D configuration."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    seq_path = out_dir / f"{spec.name}.seq"
    util_path = out_dir / f"{spec.name}.util"

    rng = _stream_for(seq_path.name, master_seed)
    items = _draw_items(rng, spec)
    quantities = _draw_quantities(rng, spec, items.shape)

    with seq_path.open("w", newline="\n") as handle:
        for row_items, row_quantities in zip(items, quantities):
            handle.write(" ".join(f"{i}:{q:g}" for i, q in zip(row_items, row_quantities)))
            handle.write("\n")

    util_rng = _stream_for(util_path.name, master_seed)
    with util_path.open("w", newline="\n") as handle:
        handle.write("# item unit_profit\n")
        for item in range(1, spec.alphabet_size + 1):
            handle.write(f"{item} {_draw_external(util_rng, spec.external_utility_skew):g}\n")

    return seq_path, util_path


def _draw_items(rng: np.random.Generator, spec: SyntheticSpec) -> np.ndarray:
    shape = (spec.sequence_count, spec.sequence_length)
    if spec.repeat_bias <= 0:
        return rng.integers(1, spec.alphabet_size + 1, size=shape)
    # Bias towards a small set of items so that occurrences collide more often;
    # this is the conflict-density knob of the worst-case scenario.
    weights = np.exp(-spec.repeat_bias * np.arange(spec.alphabet_size))
    weights = weights / weights.sum()
    return rng.choice(np.arange(1, spec.alphabet_size + 1), size=shape, p=weights)


def _draw_quantities(rng: np.random.Generator, spec: SyntheticSpec, shape) -> np.ndarray:
    if spec.cv_q <= 0:
        return np.ones(shape)
    # Lognormal with the requested coefficient of variation, shifted so that
    # every internal utility stays strictly positive as the model requires.
    sigma = np.sqrt(np.log(1 + spec.cv_q**2))
    mu = -0.5 * sigma**2
    values = rng.lognormal(mean=mu, sigma=sigma, size=shape)
    return np.maximum(values * 3.0, 1e-6)


def _draw_external(rng: np.random.Generator, skew: str) -> float:
    low, high = EXTERNAL_UTILITY_RANGE
    if skew == "uniform":
        return float(rng.integers(low, high + 1))
    if skew == "lognormal":
        return float(np.clip(rng.lognormal(mean=4.0, sigma=1.2), low, high))
    if skew == "zipf":
        return float(np.clip(rng.zipf(1.5), low, high))
    raise ValueError(f"Unknown external utility skew: {skew}")


#: Quantity-assignment protocols. The choice is not a detail: it decides whether
#: an experiment can measure anything at all.
#:
#: ``flat``
#:     Internal utility drawn uniformly from 1..5 and external from 1..1000, the
#:     convention of the quantitative utility-mining literature. Every item ends
#:     up with the same mean and the same spread, so the internal utility carries
#:     no information that distinguishes one item from another. Fine for runtime
#:     and scalability work, where the utility distribution does not matter.
#:
#: ``item-dependent``
#:     Each item is given its own quantity level, and positions vary around it.
#:     This is what measured quantities look like: some products move in bulk and
#:     some one at a time.
#:
#: **Why the choice is forced rather than defaulted.** Average utility sums over
#: the whole database, so per-occurrence variation is averaged away and only
#: item-level structure survives into the ranking. Under ``flat`` the ranking
#: provably reduces to the external-only one, and the internal-utility gate
#: experiment returns a perfect match no matter which dataset it runs on. That
#: was measured, not predicted: on ``baby`` the flat protocol produced a Jaccard
#: of 1.000 at every k, and the same data under ``item-dependent`` produced 0.82.
#: A silent default would have let that null result be read as a fact about the
#: model rather than about the protocol.
PROTOCOLS = ("flat", "item-dependent")

#: Range the per-item quantity level is drawn from, for ``item-dependent``.
ITEM_LEVEL_RANGE = (1.0, 10.0)
#: Log-normal spread of positions around their item's level.
WITHIN_ITEM_SIGMA = 0.4


def _check_protocol(protocol: str) -> str:
    if protocol not in PROTOCOLS:
        raise ValueError(
            f"protocol must be one of {PROTOCOLS!r}, got {protocol!r}. There is no default: "
            f"the flat protocol cannot exercise the internal-utility gate at all, so the "
            f"choice has to be made and recorded rather than inherited.")
    return protocol


def _draw_quantities_by_protocol(rng, items, protocol, levels):
    """Quantities for one sequence, given its items.

    Renamed away from ``_draw_quantities``: it used to carry the same name as the
    Tier D generator's helper above and, being defined later, silently replaced
    it. ``generate_synthetic`` then called this function with ``(rng, spec,
    shape)`` and would have failed on the argument count — which is why the Tier
    D generator had never produced a file. Two functions with one name is a
    collision Python resolves quietly and the reader does not.
    """
    if protocol == "flat":
        return rng.integers(INTERNAL_UTILITY_RANGE[0], INTERNAL_UTILITY_RANGE[1] + 1,
                            size=len(items))
    return [max(1, int(round(levels[i] * rng.lognormal(0.0, WITHIN_ITEM_SIGMA)))) for i in items]


def _item_levels(rng, alphabet, protocol):
    if protocol == "flat":
        return {}
    return {i: float(rng.uniform(*ITEM_LEVEL_RANGE)) for i in alphabet}


def quantity_structure(seq_path: Path) -> dict:
    """Two coefficients of variation, and only one of them predicts the ranking.

    ``cv_within`` is the average per-item spread of quantities, the quantity the
    occurrence-level results depend on. ``cv_between`` is the spread across the
    per-item means, and it is the one that survives aggregation into average
    utility. A dataset with ``cv_between`` near zero cannot move the top-k
    ranking however large ``cv_within`` is, so both belong in the dataset table.
    """
    import statistics
    from collections import defaultdict

    per_item = defaultdict(list)
    for line in Path(seq_path).read_text().splitlines():
        for token in line.split():
            item, quantity = token.split(":")
            per_item[int(item)].append(float(quantity))

    means = []
    withins = []
    for values in per_item.values():
        mean = statistics.mean(values)
        means.append(mean)
        if len(values) > 1 and mean > 0:
            withins.append(statistics.pstdev(values) / mean)
    cv_between = (statistics.pstdev(means) / statistics.mean(means)
                  if len(means) > 1 and statistics.mean(means) > 0 else 0.0)
    return {
        "distinct_items": len(per_item),
        "cv_within_items_mean": statistics.mean(withins) if withins else 0.0,
        "cv_between_item_means": cv_between,
    }


def assign_utilities_to_sequence_file(
    plain_sequence_file: Path, out_dir: Path, protocol: str, master_seed: int = 20260807,
    suffix: str = "",
) -> tuple[Path, Path]:
    """Tier C: attaches quantities to a real-order sequence dataset of integer items."""
    _check_protocol(protocol)
    plain_sequence_file = Path(plain_sequence_file)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = plain_sequence_file.stem + suffix
    seq_path = out_dir / f"{stem}.seq"
    util_path = out_dir / f"{stem}.util"

    lines = [l.split() for l in plain_sequence_file.read_text().splitlines() if l.split()]
    alphabet = sorted({int(t) for line in lines for t in line})

    rng = _stream_for(seq_path.name, master_seed)
    levels = _item_levels(rng, alphabet, protocol)
    with seq_path.open("w", newline="\n") as target:
        for line in lines:
            items = [int(t) for t in line]
            values = _draw_quantities_by_protocol(rng, items, protocol, levels)
            target.write(" ".join(f"{i}:{q}" for i, q in zip(items, values)))
            target.write("\n")

    util_rng = _stream_for(util_path.name, master_seed)
    with util_path.open("w", newline="\n") as handle:
        handle.write("# item unit_profit\n")
        for item in alphabet:
            handle.write(f"{item} {util_rng.integers(*EXTERNAL_UTILITY_RANGE)}\n")
    _write_quantity_report(seq_path, protocol, master_seed)
    return seq_path, util_path


def assign_utilities_to_character_file(
    plain_file: Path, out_dir: Path, protocol: str, master_seed: int = 20260807,
    suffix: str = "", external_range: tuple[int, int] = (1, 10),
) -> tuple[Path, Path]:
    """Tier C for the non-overlapping line: bare character sequences, one per line.

    These files carry no quantities at all, so both factors are assigned. The
    character alphabet is mapped to item identifiers in ascending character
    order and the mapping is written alongside, so a pattern reported by one of
    those tools can be read back.

    The external range defaults to 1..10 rather than 1..1000 because the authors
    of that line assign one utility per item with ``random.randint(1, 10)``, as
    their own ``Utility.py`` shows. Comparing against their published numbers on
    their data means using their scale; whichever range is used has to be stated.
    """
    _check_protocol(protocol)
    plain_file = Path(plain_file)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = plain_file.stem + suffix
    seq_path = out_dir / f"{stem}.seq"
    util_path = out_dir / f"{stem}.util"
    map_path = out_dir / f"{stem}.charmap"

    lines = [l.strip() for l in plain_file.read_text().splitlines() if l.strip()]
    alphabet = sorted({c for line in lines for c in line})
    item_of = {c: i + 1 for i, c in enumerate(alphabet)}

    rng = _stream_for(seq_path.name, master_seed)
    levels = _item_levels(rng, [item_of[c] for c in alphabet], protocol)
    with seq_path.open("w", newline="\n") as target:
        for line in lines:
            items = [item_of[c] for c in line]
            values = _draw_quantities_by_protocol(rng, items, protocol, levels)
            target.write(" ".join(f"{i}:{q}" for i, q in zip(items, values)))
            target.write("\n")

    util_rng = _stream_for(util_path.name, master_seed)
    with util_path.open("w", newline="\n") as handle:
        handle.write("# item unit_profit\n")
        for c in alphabet:
            handle.write(f"{item_of[c]} {util_rng.integers(*external_range)}\n")

    map_path.write_text("# character item\n"
                        + "".join(f"{c} {item_of[c]}\n" for c in alphabet), newline="\n")
    _write_quantity_report(seq_path, protocol, master_seed)
    return seq_path, util_path


def _write_quantity_report(seq_path: Path, protocol: str, master_seed: int) -> None:
    import json
    report = {"protocol": protocol, "master_seed": master_seed,
              "item_level_range": list(ITEM_LEVEL_RANGE) if protocol == "item-dependent" else None,
              "within_item_sigma": WITHIN_ITEM_SIGMA if protocol == "item-dependent" else None,
              "internal_utility_range": list(INTERNAL_UTILITY_RANGE) if protocol == "flat" else None}
    report.update(quantity_structure(seq_path))
    seq_path.with_suffix(".quantity.json").write_text(json.dumps(report, indent=2) + "\n", newline="\n")


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    digest.update(Path(path).read_bytes())
    return digest.hexdigest()


def write_manifest(files: list[Path], manifest_path: Path) -> None:
    """Checksum manifest pinning the exact bytes a published run consumed."""
    lines = [f"{sha256_of(f)}  {Path(f).name}" for f in sorted(files, key=lambda p: Path(p).name)]
    Path(manifest_path).write_text("\n".join(lines) + "\n", newline="\n")


def verify_determinism(spec: SyntheticSpec, tmp_root: Path, master_seed: int = 20260807) -> None:
    """Generates the same file alone and inside a batch, then compares bytes."""
    alone = Path(tmp_root) / "alone"
    batch = Path(tmp_root) / "batch"
    seq_alone, util_alone = generate_synthetic(spec, alone, master_seed)

    for other in (spec, SyntheticSpec(**{**asdict(spec), "name": spec.name + "_decoy"})):
        generate_synthetic(other, batch, master_seed)
    seq_batch = batch / seq_alone.name
    util_batch = batch / util_alone.name

    for a, b in ((seq_alone, seq_batch), (util_alone, util_batch)):
        if sha256_of(a) != sha256_of(b):
            raise AssertionError(
                f"{a.name} differs depending on what it was generated alongside. "
                f"The stream is shared across the batch; seed per file instead."
            )


# --------------------------------------------------------------------------
# Two-point quantities: a spike of height M on a floor of 1
# --------------------------------------------------------------------------
#
# Written 2026-08-24 after trying to regenerate an existing family that uses this
# protocol and failing. The failure is the reason this exists, and it is worth
# stating: those files carry a sidecar naming the protocol, the master seed, M, p
# and the resulting spike count, and every one of those figures checks out against
# the data. They still cannot be reproduced, because the sidecar describes the
# QUANTITY stream and nothing else -- not the alphabet, not the sequence count or
# length, not the seed the ITEMS were drawn from. Fifty-six seeding conventions
# were tried against the first eight items and none matched.
#
# A provenance record has to cover every stream that touched the bytes. One that
# covers most of them looks complete and is not, and the only way to find that out
# is to try to reproduce the file. So the spec below carries the item parameters
# too, and the sidecar it writes is the whole of what regeneration needs.


@dataclass(frozen=True)
class TwoPointSpec:
    """Everything regeneration needs -- items included, which is the point."""

    name: str
    sequence_count: int
    sequence_length: int
    alphabet_size: int
    spike_height: float        # M: the value a spike takes
    spike_probability: float   # p: chance any one position is a spike
    master_seed: int

    @property
    def positions(self) -> int:
        return self.sequence_count * self.sequence_length

    @property
    def cv_analytic(self) -> float:
        """Coefficient of variation of a two-point law, before sampling."""
        m = self.spike_height
        p = self.spike_probability
        mean = 1 + p * (m - 1)
        second = 1 + p * (m * m - 1)
        return ((second - mean * mean) ** 0.5) / mean


def generate_two_point(spec: TwoPointSpec, out_dir: Path) -> tuple[Path, Path, Path]:
    """Writes ``<name>.seq``, ``<name>.util`` and a complete provenance sidecar."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    seq_path = out_dir / f"{spec.name}.seq"
    util_path = out_dir / f"{spec.name}.util"
    meta_path = out_dir / f"{spec.name}.quantity.json"

    shape = (spec.sequence_count, spec.sequence_length)
    rng = _stream_for(seq_path.name, spec.master_seed)
    items = rng.integers(1, spec.alphabet_size + 1, size=shape)
    spikes = rng.random(size=shape) < spec.spike_probability
    quantities = np.where(spikes, spec.spike_height, 1.0)

    with seq_path.open("w", newline="\n") as handle:
        for row_items, row_quantities in zip(items, quantities):
            handle.write(" ".join(f"{i}:{q:g}" for i, q in zip(row_items, row_quantities)))
            handle.write("\n")

    with util_path.open("w", newline="\n") as handle:
        handle.write("# item unit_profit\n")
        for item in range(1, spec.alphabet_size + 1):
            handle.write(f"{item} 1\n")

    flat = quantities.reshape(-1)
    mean = float(flat.mean())
    measured_cv = float(flat.std()) / mean
    import json
    meta_path.write_text(json.dumps({
        "protocol": "two-point, spike of height M on a floor of 1",
        **asdict(spec),
        "positions": spec.positions,
        "cv_analytic": spec.cv_analytic,
        "cv_measured": measured_cv,
        "spikes": int(spikes.sum()),
        "regeneration": (
            "generate_two_point(TwoPointSpec(**fields above), out_dir) reproduces "
            "these bytes; every field the draw depends on is recorded here."
        ),
    }, indent=1) + "\n", encoding="utf-8", newline="\n")
    return seq_path, util_path, meta_path


def verify_two_point_reproducible(spec: TwoPointSpec, tmp_root: Path) -> None:
    """Generates twice into different directories and compares bytes.

    The check this family needed and did not have. It fails loudly rather than
    reporting a statistic that happens to agree, because agreeing statistics were
    exactly what made the older sidecars look sufficient.
    """
    first, _, _ = generate_two_point(spec, Path(tmp_root) / "a")
    second, _, _ = generate_two_point(spec, Path(tmp_root) / "b")
    if first.read_bytes() != second.read_bytes():
        raise AssertionError(
            f"{spec.name} did not reproduce byte for byte, so the spec does not "
            f"capture everything the draw depends on."
        )
