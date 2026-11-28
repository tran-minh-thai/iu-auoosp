# SPDX-License-Identifier: MIT
"""Aggregation rules for the experimental protocol.

Two rules are enforced here rather than left to discipline:

* the number of repetitions is tiered by how long a single run takes, because
  measurement noise takes a larger share of a shorter measurement;
* variability is reported in the same cell as the value it belongs to, in the
  form mean±sd, for any quantity that is not invariant by design. Quantities
  that are invariant by design get no ± at all; saying once that they are
  invariant is enough, and a ± on them is noise.
"""

from __future__ import annotations

import numpy as np
import pandas as pd

# Single-run duration in seconds -> minimum repetitions.
REPETITION_TIERS = ((1.0, 15), (10.0, 10), (120.0, 5), (float("inf"), 3))


def required_repetitions(single_run_seconds: float) -> int:
    for upper, count in REPETITION_TIERS:
        if single_run_seconds < upper:
            return count
    return 3


def check_repetitions(rows: pd.DataFrame, group_columns: list[str]) -> pd.DataFrame:
    """Reports configurations that were repeated fewer times than the tier demands."""
    records = []
    for key, group in rows.groupby(group_columns):
        seconds = group["wall_ms_total"].mean() / 1000.0
        needed = required_repetitions(seconds)
        actual = len(group)
        records.append(
            {
                **dict(zip(group_columns, key if isinstance(key, tuple) else (key,))),
                "mean_seconds": seconds,
                "repetitions_required": needed,
                "repetitions_actual": actual,
                "sufficient": actual >= needed,
            }
        )
    return pd.DataFrame.from_records(records)


def mean_sd_cell(values: pd.Series, decimals: int = 2) -> str:
    """Table cell for a machine-dependent quantity."""
    return f"{values.mean():.{decimals}f}±{values.std(ddof=1):.{decimals}f}"


def median_iqr_cell(values: pd.Series, decimals: int = 3) -> str:
    """Table cell for a skewed distribution, e.g. over-estimation ratios."""
    q1, q2, q3 = np.percentile(values, [25, 50, 75])
    return f"{q2:.{decimals}f} [{q1:.{decimals}f}, {q3:.{decimals}f}]"


def invariant_cell(values: pd.Series) -> str:
    """Table cell for a quantity that is invariant by design.

    Raises if it turns out not to be invariant, which means either the run is
    non-deterministic or the quantity was misclassified.
    """
    unique = values.unique()
    if len(unique) != 1:
        raise AssertionError(
            f"A quantity declared invariant took {len(unique)} distinct values: {unique[:5]}"
        )
    return str(unique[0])


def is_below_noise(values_a: pd.Series, values_b: pd.Series) -> bool:
    """True when the difference between two configurations is smaller than the
    measurement noise, in which case it must not be published as a difference."""
    gap = abs(values_a.mean() - values_b.mean())
    noise = max(values_a.std(ddof=1), values_b.std(ddof=1))
    return gap <= noise


def cpu_wall_divergence_ok(rows: pd.DataFrame, tolerance: float = 0.15) -> pd.DataFrame:
    """Flags rows where CPU and wall time diverge enough to make the host suspect."""
    flagged = rows[(rows["cpu_to_wall_ratio"] < 1 - tolerance) | (rows["cpu_to_wall_ratio"] > 1 + tolerance)]
    return flagged[["run_id", "dataset", "algorithm", "cpu_to_wall_ratio", "wall_ms_total"]]
