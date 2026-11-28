# SPDX-License-Identifier: MIT
"""Figure builders.

Conventions fixed here because changing them later means redrawing everything:

* output is vector PDF, one figure per file, named ``FigureN_Description.pdf``;
* every label, tick, legend entry and axis title is English, and numbers use a
  decimal point and a thousands comma;
* the run identity is stamped into the PDF metadata, so a figure can always be
  traced back to the run that produced it.
"""

from __future__ import annotations

import sys
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
from matplotlib.ticker import FuncFormatter  # noqa: E402

# Run as a script from tools/, so the sibling module is imported by path.
sys.path.insert(0, str(Path(__file__).resolve().parent))
import raw_io  # noqa: E402

THOUSANDS = FuncFormatter(lambda value, _: f"{value:,.0f}")


def _new_axes(xlabel: str, ylabel: str, figsize=(5.2, 3.4)):
    fig, ax = plt.subplots(figsize=figsize)
    ax.set_xlabel(xlabel)
    ax.set_ylabel(ylabel)
    ax.grid(True, linewidth=0.4, alpha=0.4)
    return fig, ax


def _save(fig, path: Path, run: raw_io.Run) -> Path:
    path = Path(path)
    if not path.name.startswith("Figure") or path.suffix != ".pdf":
        raise ValueError(f"Figure files must be named FigureN_Description.pdf, got {path.name}")
    path.parent.mkdir(parents=True, exist_ok=True)
    fig.tight_layout()
    fig.savefig(
        path,
        format="pdf",
        metadata={
            "Title": path.stem,
            "Subject": f"run_id={run.run_id} scenario={run.scenario}",
            "Creator": f"tools/figures.py, git_commit={run.meta.get('git_commit', 'unknown')}",
        },
    )
    plt.close(fig)
    return path


def figure_selection_gap_vs_quantity_variation(run: raw_io.Run, out_path: Path) -> Path:
    """Selection gap against the quantity-variation knob of the Tier D generator.

    The central figure of the mechanism argument: it shows how much exact
    occurrence selection can gain as occurrences of one pattern stop being
    interchangeable. It is the figure to reach for when real datasets turn out
    not to separate the selection rules, because it demonstrates the mechanism
    without swapping the datasets that failed to.
    """
    rows = run.rows.sort_values("cv_q")
    fig, ax = _new_axes("Quantity coefficient of variation", "Relative gap to optimal selection")
    ax.plot(rows["cv_q"], rows["delta_opt_vs_greedy_median"], marker="o", label="Earliest-finish greedy")
    ax.plot(rows["cv_q"], rows["delta_opt_vs_endpoint_dp_median"], marker="s", label="Endpoint DP")
    ax.legend(frameon=False)
    return _save(fig, out_path, run)


def figure_overestimation_boxplot(run: raw_io.Run, out_path: Path) -> Path:
    """Distribution of bound / exact value, per bound, per dataset.

    A distribution rather than a mean, because a bound that is tight on most
    candidates and hopeless on a few prunes differently from one that is
    uniformly mediocre, and the mean hides that.
    """
    bounds = sorted(run.rows["bound"].unique())
    data = [run.rows.loc[run.rows["bound"] == b, "over_estimation_ratio"] for b in bounds]
    fig, ax = _new_axes("Upper bound", "Bound / exact value")
    ax.boxplot(data, tick_labels=bounds, showfliers=True)
    ax.axhline(1.0, linestyle="--", linewidth=0.8)
    return _save(fig, out_path, run)


def figure_scalability(run: raw_io.Run, out_path: Path) -> Path:
    """Runtime against database size, one line per algorithm.

    Subsets are order-preserving prefixes of the sequence file. Shuffling before
    subsetting would measure a different problem, since every measure here is
    defined over positions.
    """
    fig, ax = _new_axes("Number of sequences", "Wall-clock time (ms)")
    for algorithm, group in run.rows.groupby("algorithm"):
        aggregated = group.groupby("sequence_count")["wall_ms_total"].agg(["mean", "std"]).reset_index()
        ax.errorbar(
            aggregated["sequence_count"],
            aggregated["mean"],
            yerr=aggregated["std"],
            marker="o",
            capsize=3,
            label=algorithm,
        )
    ax.set_xscale("log")
    ax.set_yscale("log")
    ax.xaxis.set_major_formatter(THOUSANDS)
    ax.legend(frameon=False)
    return _save(fig, out_path, run)


def figure_phase_breakdown(run: raw_io.Run, out_path: Path) -> Path:
    """Stacked share of wall time per phase, per dataset.

    Read this before interpreting the ablation table: where occurrence
    selection does not dominate, ablation arms differ in work but not in
    measured time, and the conclusions have to rest on the invariant counters.
    """
    phases = [c for c in run.rows.columns if c.startswith("wall_ms_") and c != "wall_ms_total"]
    grouped = run.rows.groupby("dataset")[phases].mean()
    shares = grouped.div(grouped.sum(axis=1), axis=0)

    fig, ax = _new_axes("Dataset", "Share of wall-clock time")
    bottom = None
    for phase in phases:
        label = phase.replace("wall_ms_", "").replace("_", " ").title()
        ax.bar(shares.index, shares[phase], bottom=bottom, label=label)
        bottom = shares[phase] if bottom is None else bottom + shares[phase]
    ax.legend(frameon=False, fontsize=8)
    return _save(fig, out_path, run)
