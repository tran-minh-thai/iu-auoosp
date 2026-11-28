# SPDX-License-Identifier: MIT
"""Exact reference solver for WMNOS.

Formulation. One binary variable per occurrence, one constraint per position:

    maximise   sum_o ou(o) * x_o
    subject to sum_{o : p in o} x_o <= 1   for every position p
               x_o in {0,1}

This is weighted set packing stated directly, with no assumption about
interleaving. It is the reference that decides whether a candidate algorithm is
exact, and it is the tool for the open complexity question: the integrality gap
of the linear relaxation, measured over real instances, is evidence about how
far the ordered structure is from the general packing problem.

Instances are small by construction. The solver is used to certify algorithms,
not to mine.
"""

from __future__ import annotations

from dataclasses import dataclass

try:  # pragma: no cover - availability differs per environment
    import pulp

    _HAS_PULP = True
except ImportError:  # pragma: no cover
    _HAS_PULP = False


@dataclass(frozen=True)
class OccurrenceInstance:
    """One (pattern, sequence) selection instance."""

    positions: list[tuple[int, ...]]
    utilities: list[float]

    def __post_init__(self):
        if len(self.positions) != len(self.utilities):
            raise ValueError("positions and utilities differ in length")


@dataclass(frozen=True)
class OracleResult:
    optimum: float
    selected: list[int]
    lp_relaxation: float | None
    integrality_gap: float | None
    solver: str


def solve_exact(instance: OccurrenceInstance, with_relaxation: bool = True) -> OracleResult:
    if _HAS_PULP:
        return _solve_with_pulp(instance, with_relaxation)
    return _solve_by_enumeration(instance)


def _solve_with_pulp(instance: OccurrenceInstance, with_relaxation: bool) -> OracleResult:
    def build(binary: bool):
        problem = pulp.LpProblem("wmnos", pulp.LpMaximize)
        category = "Binary" if binary else "Continuous"
        variables = [
            pulp.LpVariable(f"x_{i}", lowBound=0, upBound=1, cat=category)
            for i in range(len(instance.positions))
        ]
        problem += pulp.lpSum(u * v for u, v in zip(instance.utilities, variables))
        by_position: dict[int, list[int]] = {}
        for index, positions in enumerate(instance.positions):
            for p in positions:
                by_position.setdefault(p, []).append(index)
        for p, indices in by_position.items():
            problem += pulp.lpSum(variables[i] for i in indices) <= 1, f"position_{p}"
        problem.solve(pulp.PULP_CBC_CMD(msg=False))
        return problem, variables

    integer_problem, integer_vars = build(binary=True)
    optimum = pulp.value(integer_problem.objective)
    selected = [i for i, v in enumerate(integer_vars) if v.value() and v.value() > 0.5]

    relaxation = None
    gap = None
    if with_relaxation:
        lp_problem, _ = build(binary=False)
        relaxation = pulp.value(lp_problem.objective)
        gap = None if not optimum else relaxation / optimum

    return OracleResult(float(optimum), selected, relaxation, gap, "cbc")


def _solve_by_enumeration(instance: OccurrenceInstance) -> OracleResult:
    """Fallback used when no solver is installed.

    Refuses large instances rather than running for hours, so that a missing
    dependency surfaces as an explicit error instead of as a run that never
    finishes and then gets described as a property of the problem.
    """
    n = len(instance.positions)
    if n > 22:
        raise RuntimeError(
            f"No LP solver available and the instance has {n} occurrences. "
            f"Install pulp (see requirements.txt) instead of shrinking the instance silently."
        )
    conflict = [[False] * n for _ in range(n)]
    for i in range(n):
        set_i = set(instance.positions[i])
        for j in range(i + 1, n):
            share = bool(set_i.intersection(instance.positions[j]))
            conflict[i][j] = conflict[j][i] = share

    best_value = 0.0
    best_set: list[int] = []

    def search(index: int, chosen: list[int], accumulated: float, remaining: float) -> None:
        nonlocal best_value, best_set
        if accumulated + remaining <= best_value:
            return
        if index == n:
            if accumulated > best_value:
                best_value, best_set = accumulated, list(chosen)
            return
        rest = remaining - instance.utilities[index]
        if all(not conflict[c][index] for c in chosen):
            chosen.append(index)
            search(index + 1, chosen, accumulated + instance.utilities[index], rest)
            chosen.pop()
        search(index + 1, chosen, accumulated, rest)

    search(0, [], 0.0, sum(instance.utilities))
    return OracleResult(best_value, best_set, None, None, "enumeration")
