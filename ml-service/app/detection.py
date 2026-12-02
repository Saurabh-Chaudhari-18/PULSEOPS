"""Anomaly detection over per-minute service metrics.

Design (ADR-023): explainable robust statistics, not a black box.

For each series the newest ``evaluation_points`` points are compared with the
baseline formed by everything before them:

* baseline centre = median, spread = 1.4826 x MAD (median absolute deviation),
  floored so that a perfectly flat baseline cannot turn noise into "infinite" z;
* observed = median of the evaluation window, so one odd minute is not an anomaly
  but a sustained change is;
* score = robust z = (observed - centre) / spread.

An anomaly needs BOTH a high score AND a change that matters in practice (relative
and absolute floors per metric), so tiny services with near-zero variance do not
raise alarms for a 3 ms wobble. Every result carries a human-readable reason.
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Optional, Sequence

import numpy as np

MAD_TO_SIGMA = 1.4826


class Metric(str, Enum):
    REQUEST_RATE = "request_rate"            # requests per second
    RESPONSE_LATENCY = "response_latency"    # p95 ms
    ERROR_RATE = "error_rate"                # 5xx fraction 0..1
    DB_DURATION = "db_duration"              # p95 ms
    CONNECTION_UTILIZATION = "connection_utilization"  # used / max, 0..1


class Sensitivity(str, Enum):
    LOW = "low"
    MEDIUM = "medium"
    HIGH = "high"


Z_THRESHOLD = {Sensitivity.LOW: 4.5, Sensitivity.MEDIUM: 3.5, Sensitivity.HIGH: 3.0}


@dataclass(frozen=True)
class Point:
    value: Optional[float]
    samples: Optional[int] = None   # requests/calls behind the value, when meaningful


@dataclass(frozen=True)
class Rules:
    """Practical-significance guards for one metric."""

    direction: str            # "up", or "both" (request rate can also drop)
    spread_floor_abs: float   # minimum spread in the metric's unit
    spread_floor_rel: float   # minimum spread as a fraction of the baseline centre
    min_delta_abs: float      # observed must differ from centre by at least this
    min_ratio: float          # ... and be at least this many times the centre (upward)
    min_samples: int          # points backed by fewer samples are ignored (0 = no check)
    unit: str
    min_observed: float = 0.0  # upward findings need at least this level (pool use only matters when high)


RULES = {
    Metric.RESPONSE_LATENCY: Rules("up", 5.0, 0.10, 50.0, 1.5, 3, "ms"),
    Metric.DB_DURATION: Rules("up", 2.0, 0.10, 20.0, 1.5, 3, "ms"),
    Metric.ERROR_RATE: Rules("up", 0.005, 0.25, 0.02, 1.0, 1, ""),
    Metric.REQUEST_RATE: Rules("both", 0.02, 0.10, 0.2, 2.0, 0, "req/s"),
    Metric.CONNECTION_UTILIZATION: Rules("up", 0.02, 0.10, 0.2, 1.25, 0, "", min_observed=0.5),
}

MIN_BASELINE_POINTS = 30
MAX_SCORE = 1_000.0
#: Usable points needed from each earlier day before it counts.
MIN_SEASONAL_POINTS = 15
#: Earlier days that must all agree before a change counts as usual for the time of day. With one day
#: only, a repeat of yesterday's outage would look "usual"; it takes a real pattern to suppress.
MIN_SEASONAL_DAYS = 2


@dataclass(frozen=True)
class Finding:
    anomaly_type: str       # spike | drop
    severity: str           # critical | high | medium | low
    score: float
    observed: float
    expected: float
    spread: float
    baseline_points: int
    evaluation_points: int
    reason: str
    #: Usual value at this time of day on earlier days, when those days were compared.
    seasonal_expected: Optional[float] = None


@dataclass(frozen=True)
class Skip:
    reason: str


@dataclass(frozen=True)
class Seasonal:
    """Far from the last hours, but usual for this time of day: not an anomaly."""

    expected: float


def _usable(points: Sequence[Point], rules: Rules) -> np.ndarray:
    values = [
        p.value
        for p in points
        if p.value is not None
        and np.isfinite(p.value)
        and (rules.min_samples == 0 or (p.samples or 0) >= rules.min_samples)
    ]
    return np.asarray(values, dtype=float)


def detect(
    metric: Metric,
    points: Sequence[Point],
    evaluation_points: int = 5,
    sensitivity: Sensitivity = Sensitivity.MEDIUM,
    seasonal: Optional[Sequence[Sequence[Point]]] = None,
) -> Finding | Skip | Seasonal | None:
    """Return a Finding, a Skip explaining why the series was not judged, Seasonal when the change is
    usual for this time of day, or None (normal).

    ``seasonal`` holds, per earlier day, the same metric around the same time of day (the backend
    sends yesterday and a week ago). A change that is far from the last hours but usual for this
    time on *every* one of those days — a morning ramp-up, a nightly batch — is not reported. With
    fewer than two usable days the series is judged on recent history alone.
    """
    rules = RULES[metric]
    if evaluation_points < 1 or len(points) <= evaluation_points:
        return Skip("not enough points to separate a baseline from the evaluation window")

    baseline = _usable(points[:-evaluation_points], rules)
    recent_points = points[-evaluation_points:]
    recent = _usable(recent_points, rules)
    if baseline.size < MIN_BASELINE_POINTS:
        return Skip(f"insufficient history: {baseline.size} usable baseline points, "
                    f"{MIN_BASELINE_POINTS} needed")
    # A sustained change needs most of the window, not one lucky minute.
    needed = max(1, (evaluation_points + 1) // 2)
    if metric == Metric.REQUEST_RATE:
        # Missing minutes mean no requests at all: that is information for a drop.
        recent = np.asarray([0.0 if p.value is None else p.value for p in recent_points], dtype=float)
    elif recent.size < needed:
        return Skip(f"only {recent.size} usable points in the evaluation window, {needed} needed")

    centre = float(np.median(baseline))
    mad = float(np.median(np.abs(baseline - centre)))
    spread = max(MAD_TO_SIGMA * mad, rules.spread_floor_abs, rules.spread_floor_rel * abs(centre))
    observed = float(np.median(recent))
    z = (observed - centre) / spread
    threshold = Z_THRESHOLD[sensitivity]

    if metric == Metric.ERROR_RATE:
        errors = sum((p.value or 0.0) * (p.samples or 0) for p in recent_points if p.value is not None)
        if errors < 5:
            return None

    if z >= threshold:
        delta = observed - centre
        if delta < rules.min_delta_abs:
            return None
        if centre > 0 and observed < centre * rules.min_ratio:
            return None
        if observed < rules.min_observed:
            return None
        usual = _seasonal_days(metric, seasonal, rules)
        if usual and not any(_still_up(metric, observed, u, rules, threshold) for u in usual):
            return Seasonal(_usual_value(usual))
        severity = _severity_up(metric, observed, centre)
        return Finding("spike", severity, min(z, MAX_SCORE), observed, centre, spread, int(baseline.size),
                       evaluation_points, _reason(metric, "above", observed, centre, z, rules, usual),
                       _usual_value(usual))

    if rules.direction == "both" and z <= -threshold:
        if centre < 0.2 or observed > centre * 0.5 or centre - observed < rules.min_delta_abs:
            return None
        usual = _seasonal_days(metric, seasonal, rules)
        if usual and not any(_still_down(observed, u, rules, threshold) for u in usual):
            return Seasonal(_usual_value(usual, up=False))
        drop = 1.0 - observed / centre
        severity = "critical" if drop >= 0.9 else "high" if drop >= 0.75 else "medium"
        return Finding("drop", severity, min(-z, MAX_SCORE), observed, centre, spread, int(baseline.size),
                       evaluation_points, _reason(metric, "below", observed, centre, -z, rules, usual),
                       _usual_value(usual, up=False))
    return None


def _seasonal_days(metric: Metric, seasonal: Optional[Sequence[Sequence[Point]]], rules: Rules):
    """(centre, spread) per earlier day with enough data; empty unless at least MIN_SEASONAL_DAYS have it."""
    days = [d for d in (_seasonal_centre(metric, day, rules) for day in (seasonal or [])) if d is not None]
    return days if len(days) >= MIN_SEASONAL_DAYS else []


def _usual_value(days, up: bool = True) -> Optional[float]:
    """The earlier days' usual level: the lowest for a rise, the highest for a drop (the fairest comparison)."""
    if not days:
        return None
    centres = [c for c, _ in days]
    return float(min(centres) if up else max(centres))


def _seasonal_centre(metric: Metric, seasonal: Sequence[Point], rules: Rules):
    """(centre, spread) of one earlier day, or None when there is too little of it."""
    if not seasonal:
        return None
    if metric == Metric.REQUEST_RATE:
        # As in the evaluation window, a missing minute means no requests at all.
        values = np.asarray([0.0 if p.value is None else p.value for p in seasonal
                             if p.value is None or np.isfinite(p.value)], dtype=float)
    else:
        values = _usable(seasonal, rules)
    if values.size < MIN_SEASONAL_POINTS:
        return None
    centre = float(np.median(values))
    mad = float(np.median(np.abs(values - centre)))
    spread = max(MAD_TO_SIGMA * mad, rules.spread_floor_abs, rules.spread_floor_rel * abs(centre))
    return centre, spread


def _still_up(metric: Metric, observed: float, usual, rules: Rules, threshold: float) -> bool:
    """The same tests as against recent history, against the usual value for this time of day."""
    centre, spread = usual
    if (observed - centre) / spread < threshold or observed - centre < rules.min_delta_abs:
        return False
    return centre <= 0 or observed >= centre * rules.min_ratio


def _still_down(observed: float, usual, rules: Rules, threshold: float) -> bool:
    centre, spread = usual
    if (observed - centre) / spread > -threshold:
        return False
    return centre >= 0.2 and observed <= centre * 0.5 and centre - observed >= rules.min_delta_abs


def _severity_up(metric: Metric, observed: float, centre: float) -> str:
    if metric == Metric.ERROR_RATE:
        return ("critical" if observed >= 0.25 else "high" if observed >= 0.10
                else "medium" if observed >= 0.05 else "low")
    if metric == Metric.CONNECTION_UTILIZATION:
        return ("critical" if observed >= 0.95 else "high" if observed >= 0.85
                else "medium" if observed >= 0.70 else "low")
    ratio = observed / centre if centre > 0 else float("inf")
    if metric == Metric.REQUEST_RATE:
        return "high" if ratio >= 10 else "medium" if ratio >= 5 else "low"
    return ("critical" if ratio >= 10 else "high" if ratio >= 5
            else "medium" if ratio >= 2.5 else "low")


def _fmt(metric: Metric, value: float) -> str:
    if metric in (Metric.ERROR_RATE, Metric.CONNECTION_UTILIZATION):
        return f"{value * 100:.1f}%"
    if metric == Metric.REQUEST_RATE:
        return f"{value:.2f} req/s"
    # Sub-10 ms values keep a decimal so "usual 0.7 ms (2087x)" reads consistently.
    return f"{value:.1f} ms" if abs(value) < 10 else f"{value:.0f} ms"


_LABEL = {
    Metric.REQUEST_RATE: "Request rate",
    Metric.RESPONSE_LATENCY: "p95 latency",
    Metric.ERROR_RATE: "Error rate",
    Metric.DB_DURATION: "Database p95",
    Metric.CONNECTION_UTILIZATION: "Connection pool utilisation",
}


def _reason(metric: Metric, direction: str, observed: float, centre: float, z: float, rules: Rules,
            usual=None) -> str:
    text = f"{_LABEL[metric]} {_fmt(metric, observed)} is far {direction} its usual {_fmt(metric, centre)}"
    if centre > 0 and metric not in (Metric.ERROR_RATE, Metric.CONNECTION_UTILIZATION):
        text += f" ({observed / centre:.1f}x)"
    text += f"; robust z-score {z:.1f}"
    if usual:
        text += f"; also unusual for this time of day (usually {_fmt(metric, _usual_value(usual, direction == 'above'))})"
    return text
