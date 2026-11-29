import { fmtCount, fmtMs, fmtPct, fmtRate } from './numbers';

/** Human names and value formats for anomaly metrics. */
export const metricLabel: Record<string, string> = {
  response_latency: 'Response latency (p95)',
  error_rate: 'Server error rate',
  request_rate: 'Request rate',
  db_duration: 'Database p95',
  connection_utilization: 'Connection pool use',
};

export function formatMetric(metric: string, value: number | null | undefined): string {
  if (value === null || value === undefined) return '—';
  switch (metric) {
    case 'response_latency':
    case 'db_duration':
      return fmtMs(value);
    case 'error_rate':
    case 'connection_utilization':
      return fmtPct(value);
    case 'request_rate':
      return fmtRate(value);
    default:
      return fmtCount(value);
  }
}
