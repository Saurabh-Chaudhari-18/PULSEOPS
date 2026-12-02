import type { AlertMetric } from '../../api/types';

export interface MetricMeta {
  label: string;
  unit: string;
  threshold: boolean;
  traffic: boolean;
  defaultOperator: 'gt' | 'gte' | 'lt' | 'lte';
  defaultThreshold: number;
  help: string;
}

/** Mirrors the backend's AlertMetrics: units and which settings apply to each metric. */
export const METRICS: Record<AlertMetric, MetricMeta> = {
  error_rate: {
    label: 'Server error rate',
    unit: '%',
    threshold: true,
    traffic: true,
    defaultOperator: 'gt',
    defaultThreshold: 5,
    help: 'Share of requests answered with 5xx.',
  },
  availability: {
    label: 'Availability',
    unit: '%',
    threshold: true,
    traffic: true,
    defaultOperator: 'lt',
    defaultThreshold: 99,
    help: 'Share of requests not answered with 5xx.',
  },
  p95_latency: {
    label: 'p95 latency',
    unit: 'ms',
    threshold: true,
    traffic: true,
    defaultOperator: 'gt',
    defaultThreshold: 1000,
    help: '95% of requests are faster than this.',
  },
  p99_latency: {
    label: 'p99 latency',
    unit: 'ms',
    threshold: true,
    traffic: true,
    defaultOperator: 'gt',
    defaultThreshold: 2000,
    help: '99% of requests are faster than this.',
  },
  avg_latency: {
    label: 'Average latency',
    unit: 'ms',
    threshold: true,
    traffic: true,
    defaultOperator: 'gt',
    defaultThreshold: 500,
    help: 'Mean request duration.',
  },
  request_rate: {
    label: 'Request rate',
    unit: 'req/s',
    threshold: true,
    traffic: false,
    defaultOperator: 'lt',
    defaultThreshold: 0.1,
    help: 'Requests per second, e.g. alert when traffic drops.',
  },
  db_duration: {
    label: 'Database p95',
    unit: 'ms',
    threshold: true,
    traffic: true,
    defaultOperator: 'gt',
    defaultThreshold: 200,
    help: '95% of database calls are faster than this.',
  },
  service_unavailable: {
    label: 'No requests at all',
    unit: '',
    threshold: false,
    traffic: false,
    defaultOperator: 'gte',
    defaultThreshold: 0,
    help: 'Fires when a service that has sent data receives no requests for the whole window.',
  },
  incident_opened: {
    label: 'Incident opened',
    unit: '',
    threshold: false,
    traffic: false,
    defaultOperator: 'gte',
    defaultThreshold: 0,
    help: 'Fires once for each incident at or above the rule severity.',
  },
  slo_burn_rate: {
    label: 'SLO burn rate',
    unit: '×',
    threshold: true,
    traffic: true,
    defaultOperator: 'gte',
    defaultThreshold: 14.4,
    help: 'How many times faster than allowed an SLO spends its error budget, over the window and a twelfth of it.',
  },
};

export const OPERATORS: Record<string, string> = { gt: 'above', gte: 'at or above', lt: 'below', lte: 'at or below' };

export function describeRule(
  metric: AlertMetric,
  operator: string | null,
  threshold: number | null,
  windowSeconds: number,
): string {
  const m = METRICS[metric];
  if (metric === 'incident_opened') return 'When an incident opens';
  const window = windowSeconds % 3600 === 0 ? `${windowSeconds / 3600} h` : `${windowSeconds / 60} min`;
  if (metric === 'service_unavailable') return `No requests for ${window}`;
  if (metric === 'slo_burn_rate') return `Budget burning ${OPERATORS[operator ?? 'gte']} ${threshold}× over ${window}`;
  return `${m.label} ${OPERATORS[operator ?? 'gt']} ${threshold}${m.unit === '%' ? '%' : ` ${m.unit}`} over ${window}`;
}
