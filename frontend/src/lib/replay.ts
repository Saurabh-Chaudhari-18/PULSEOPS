import type { ReplayRun, ReplayStatus } from '../api/types';
import type { Health } from './format';

export const replayStatusView: Record<ReplayStatus, { label: string; health: Health }> = {
  queued: { label: 'Waiting to start', health: 'idle' },
  running: { label: 'Running', health: 'watch' },
  done: { label: 'Finished', health: 'ok' },
  failed: { label: 'Failed', health: 'critical' },
  cancelled: { label: 'Cancelled', health: 'idle' },
};

export function isActive(run: Pick<ReplayRun, 'status'>): boolean {
  return run.status === 'queued' || run.status === 'running';
}

/** Quick choices in the replay dialog, in hours back from now. */
export const PERIOD_PRESETS = [
  { key: '1h', label: 'Last hour', hours: 1 },
  { key: '3h', label: 'Last 3 hours', hours: 3 },
  { key: '12h', label: 'Last 12 hours', hours: 12 },
  { key: '24h', label: 'Last 24 hours', hours: 24 },
  { key: 'custom', label: 'Choose dates', hours: 0 },
] as const;

const pad = (n: number) => String(n).padStart(2, '0');

/** An instant as the value of a datetime-local input, in the browser's time zone, to the minute. */
export function toLocalInput(date: Date): string {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(
    date.getMinutes(),
  )}`;
}

/** A datetime-local value (browser time zone) as an instant; null when empty or invalid. */
export function fromLocalInput(value: string): Date | null {
  if (!value) return null;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}

/** What is wrong with a chosen period, in words; null when it can be replayed. */
export function periodProblem(
  from: Date | null,
  to: Date | null,
  limits: { minMinutes: number; maxHours: number },
  now: Date = new Date(),
): string | null {
  if (!from || !to) return 'Choose when the period starts and ends.';
  if (from.getTime() >= now.getTime()) return 'The period must be in the past.';
  const end = Math.min(to.getTime(), now.getTime());
  const minutes = (end - from.getTime()) / 60_000;
  if (minutes <= 0) return 'The period must start before it ends.';
  if (minutes < limits.minMinutes) return `Choose at least ${limits.minMinutes} minutes.`;
  if (minutes > limits.maxHours * 60) return `Choose at most ${limits.maxHours} hours.`;
  return null;
}

/** "1 h 15 min", "45 min", "2 days 3 h". */
export function fmtSpan(minutes: number): string {
  const m = Math.round(minutes);
  if (m < 60) return `${m} min`;
  const days = Math.floor(m / 1440);
  const hours = Math.floor((m % 1440) / 60);
  const rest = m % 60;
  if (days > 0)
    return hours > 0 ? `${days} ${days === 1 ? 'day' : 'days'} ${hours} h` : `${days} ${days === 1 ? 'day' : 'days'}`;
  return rest > 0 ? `${hours} h ${rest} min` : `${hours} h`;
}

/** How long a finished replay took: "0.8 s", "12 s", "3 min 5 s". */
export function fmtRunTime(ms: number | null | undefined): string {
  if (ms === null || ms === undefined) return '';
  if (ms < 10_000) return `${(ms / 1000).toFixed(1)} s`;
  const seconds = Math.round(ms / 1000);
  if (seconds < 60) return `${seconds} s`;
  return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
}

/** What a replay covered: the scope in words. */
export function replayScope(run: Pick<ReplayRun, 'projectName' | 'serviceName'>): string {
  if (run.serviceName) return run.serviceName;
  if (run.projectName) return `All services of ${run.projectName}`;
  return 'All applications';
}

/** One line about a replay's outcome. */
export function replayOutcome(run: ReplayRun): string {
  if (run.status === 'queued') return 'Waiting for another replay to finish.';
  if (run.status === 'running') {
    return run.cancelRequested
      ? 'Stopping…'
      : `${Math.round(run.progress * 100)}% (${run.minutesDone} of ${run.minutesTotal} minutes)`;
  }
  if (run.status === 'failed') return run.error ?? 'The replay failed.';
  if (run.status === 'cancelled') return 'Cancelled before it finished; nothing was kept.';
  const s = run.summary;
  if (!s) return 'Finished.';
  if (s.anomaliesFound === 0) return 'Nothing unusual found.';
  const incidents = s.incidentsFound === 1 ? '1 incident' : `${s.incidentsFound} incidents`;
  const anomalies = s.anomaliesFound === 1 ? '1 anomaly' : `${s.anomaliesFound} anomalies`;
  return s.incidentsFound > 0 ? `${incidents} from ${anomalies}` : `${anomalies}, no incident`;
}

/** The skip reasons of a summary in words, or null when every series could be judged. */
export function skippedText(skipReasons: Record<string, number> | undefined): string | null {
  const entries = Object.entries(skipReasons ?? {}).filter(([, n]) => n > 0);
  if (entries.length === 0) return null;
  return entries.map(([reason, n]) => `${n} × ${reason}`).join('; ');
}
