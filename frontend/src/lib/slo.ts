import type { SloStatus } from '../api/types';
import type { Health } from './format';

const DASH = '—';

/** Status is a dot and a word, never colour alone. */
export const sloStatusView: Record<SloStatus, { health: Health; label: string }> = {
  healthy: { health: 'ok', label: 'Healthy' },
  at_risk: { health: 'watch', label: 'At risk' },
  breached: { health: 'critical', label: 'Budget spent' },
  no_data: { health: 'idle', label: 'No data' },
};

function trimZeros(text: string): string {
  return text.includes('.') ? text.replace(/0+$/, '').replace(/\.$/, '') : text;
}

/** A target in percent as typed: 99.9 → "99.9%". */
export function fmtTarget(percent: number): string {
  return `${trimZeros(percent.toFixed(3))}%`;
}

/**
 * A share of good requests (0–1) with enough digits to compare with a target: 0.99962 → "99.962%".
 * Never rounds up to 100% while bad requests exist.
 */
export function fmtSli(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return DASH;
  if (value >= 1) return '100%';
  // The small nudge absorbs floating-point error (0.9996 * 100000 is 99959.99…); the cap keeps a
  // value just under 1 from reading as 100%.
  const truncated = Math.min(99_999, Math.floor(value * 100_000 + 1e-6)) / 1000;
  return `${trimZeros(truncated.toFixed(3))}%`;
}

/** Error budget left: "62%", "0%", or "Overspent by 40%". */
export function fmtBudget(remaining: number | null | undefined): string {
  if (remaining === null || remaining === undefined || Number.isNaN(remaining)) return DASH;
  if (remaining < 0) return `Overspent by ${Math.round(-remaining * 100)}%`;
  // 0.29 * 100 is 28.999…: nudge before rounding down so it reads 29%.
  return `${Math.min(100, Math.floor(remaining * 100 + 1e-6))}%`;
}

/** Burn rate: "0×", "0.4×", "16×". */
export function fmtBurn(rate: number | null | undefined): string {
  if (rate === null || rate === undefined || Number.isNaN(rate)) return DASH;
  if (rate === 0) return '0×';
  if (rate < 10) return `${trimZeros(rate.toFixed(1))}×`;
  return `${Math.round(rate)}×`;
}

/** How long the budget lasts at the current rate, or null when nothing is burning. */
export function fmtExhaustion(hours: number | null | undefined): string | null {
  if (hours === null || hours === undefined || Number.isNaN(hours)) return null;
  if (hours < 1) return 'under an hour';
  if (hours < 48) return `about ${Math.round(hours)} h`;
  return `about ${Math.round(hours / 24)} days`;
}

/** The error budget expressed as full-outage time: 99.9% over 30 days allows about 43 min. */
export function budgetAsTime(targetPercent: number, windowDays: number): string {
  const minutes = (1 - targetPercent / 100) * windowDays * 24 * 60;
  if (!Number.isFinite(minutes) || minutes <= 0) return DASH;
  if (minutes < 1) return `${Math.round(minutes * 60)} s`;
  if (minutes < 120) return `${trimZeros(minutes.toFixed(minutes < 10 ? 1 : 0))} min`;
  const hours = minutes / 60;
  if (hours < 48) return `${trimZeros(hours.toFixed(1))} h`;
  return `${trimZeros((hours / 24).toFixed(1))} days`;
}

/** Plain words for the burn rate over the last hour and six hours. */
export function burnAdvice(burn1h: number | null, burn6h: number | null): string {
  if (burn1h === null && burn6h === null) return 'No requests in the last six hours.';
  if ((burn1h ?? 0) >= 14.4) return 'Spending the budget very fast: at this rate it is gone in about two days.';
  if ((burn6h ?? 0) >= 6) return 'Spending the budget fast: at this rate it is gone in about five days.';
  if ((burn6h ?? burn1h ?? 0) > 1) return 'Spending a little faster than the budget allows.';
  return 'Within budget.';
}

/** The endpoint an SLO covers, or "All endpoints". */
export function sloScope(method: string | null, route: string | null): string {
  return method && route ? `${method} ${route}` : 'All endpoints';
}

export function windowLabel(days: number): string {
  return `${days} days`;
}

/** Target presets offered in the form; any value from 50 to 99.999 is allowed. */
export const TARGET_PRESETS = [95, 99, 99.5, 99.9, 99.95, 99.99];
