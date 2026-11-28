# SPDX-License-Identifier: MIT
"""Reading raw result files and run metadata.

Every table and figure gets its run-describing parameters from ``run_meta.json``
through this module. Typing a threshold or a repetition count into a plotting
script is how a table ends up contradicting the results it labels.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

import pandas as pd

RAW_FILENAME = "raw_results.csv"
META_FILENAME = "run_meta.json"

# Columns that are invariant across machines. A table built only from these
# needs no hardware declaration; a table containing anything else does.
MACHINE_INVARIANT_COLUMNS = {
    "candidates_generated",
    "selector_calls",
    "occurrences_enumerated",
    "nodes_visited",
    "pruned_by_bound",
    "bound_safety_violations",
    "crossing_compatible_pairs",
    "instances_with_crossing_pairs",
    "instances_evaluated",
    "delta_greedy_mean",
    "delta_greedy_positive_count",
    "delta_greedy_max",
    "result_checksum",
}

MACHINE_DEPENDENT_PREFIXES = ("wall_ms_", "cpu_ms_", "peak_heap_")


@dataclass(frozen=True)
class Run:
    """One experimental run: its identity, its environment and its raw rows."""

    run_id: str
    scenario: str
    meta: dict
    rows: pd.DataFrame
    directory: Path

    def param(self, key: str):
        """Run-describing parameter, read from metadata rather than hardcoded."""
        if key not in self.meta:
            raise KeyError(
                f"{key!r} is not recorded in {self.directory / META_FILENAME}. "
                f"Add it to RunMetadata in the Java core instead of typing it into a script."
            )
        return self.meta[key]


def load_run(run_directory: Path) -> Run:
    run_directory = Path(run_directory)
    meta_path = run_directory / META_FILENAME
    raw_path = run_directory / RAW_FILENAME
    if not meta_path.exists() or not raw_path.exists():
        raise FileNotFoundError(
            f"{run_directory} is not a complete run: expected both {META_FILENAME} and {RAW_FILENAME}."
        )
    meta = json.loads(meta_path.read_text())
    rows = pd.read_csv(raw_path)

    stamped = set(rows["run_id"].unique())
    if stamped != {meta["run_id"]}:
        raise ValueError(
            f"{raw_path} carries run ids {sorted(stamped)} but the metadata says {meta['run_id']}. "
            f"Rows from two runs must never share a file."
        )
    return Run(meta["run_id"], meta["scenario"], meta, rows, run_directory)


def load_runs(results_root: Path, scenario: str | None = None) -> list[Run]:
    """Loads every complete run under ``results_root``.

    There is deliberately no 'pick the newest directory that looks complete'
    fallback. A caller that does not name its run must fail, because a
    half-finished run silently entering a table is not recoverable after the
    fact.
    """
    runs = []
    for directory in sorted(Path(results_root).iterdir()):
        if not directory.is_dir() or not (directory / META_FILENAME).exists():
            continue
        run = load_run(directory)
        if scenario is None or run.scenario == scenario:
            runs.append(run)
    if not runs:
        raise FileNotFoundError(
            f"No complete run found under {results_root}"
            + (f" for scenario {scenario}" if scenario else "")
        )
    return runs


def assert_result_preserving(rows: pd.DataFrame, group_columns: list[str]) -> None:
    """Checks that flags claimed to preserve the output really did.

    An ablation arm that changes ``result_checksum`` is not an ablation arm; it
    is a competing method and belongs in a different table.
    """
    for key, group in rows.groupby(group_columns):
        checksums = set(group["result_checksum"].unique())
        if len(checksums) > 1:
            raise AssertionError(
                f"Configuration group {key} produced {len(checksums)} distinct top-k sets "
                f"({sorted(checksums)}). Move these rows out of the ablation table."
            )


def split_by_machine_dependence(rows: pd.DataFrame) -> tuple[list[str], list[str]]:
    """Returns (invariant columns, machine-dependent columns) present in ``rows``."""
    invariant, dependent = [], []
    for column in rows.columns:
        if column.startswith(MACHINE_DEPENDENT_PREFIXES) or column == "cpu_to_wall_ratio":
            dependent.append(column)
        elif column in MACHINE_INVARIANT_COLUMNS:
            invariant.append(column)
    return invariant, dependent
