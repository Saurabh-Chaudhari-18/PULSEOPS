import { Box, Typography } from '@mui/material';
import type { IncidentStatus, Severity } from '../api/types';
import type { Health } from '../lib/format';
import { tokens } from '../theme';
import { Signal } from './Signal';

const severityHealth: Record<Severity, Health> = {
  critical: 'critical',
  high: 'critical',
  medium: 'watch',
  low: 'idle',
};
const severityText: Record<Severity, string> = { critical: 'Critical', high: 'High', medium: 'Medium', low: 'Low' };

/** Severity is a dot and a word; critical and high share the red dot, the word tells them apart. */
export function SeverityLabel({ severity }: { severity: Severity | string }) {
  const s = (severity as Severity) in severityText ? (severity as Severity) : 'low';
  return <Signal health={severityHealth[s]} label={severityText[s]} />;
}

const statusText: Record<IncidentStatus, string> = {
  open: 'Open',
  investigating: 'Investigating',
  acknowledged: 'Acknowledged',
  resolved: 'Resolved',
  closed: 'Closed',
};

export function IncidentStatusLabel({ status }: { status: IncidentStatus | string }) {
  const active = status === 'open' || status === 'investigating' || status === 'acknowledged';
  return (
    <Box
      component="span"
      sx={{
        display: 'inline-block',
        px: 1,
        py: 0.25,
        borderRadius: 1,
        fontSize: 12.5,
        fontWeight: 600,
        border: `1px solid ${active ? tokens.ruleStrong : tokens.rule}`,
        color: active ? tokens.ink : tokens.muted,
        bgcolor: status === 'open' ? tokens.cobaltSoft : 'transparent',
      }}
    >
      {statusText[status as IncidentStatus] ?? status}
    </Box>
  );
}

export const statusLabel = statusText;

/** A trace or span ID in machine type, shortened. */
export function ShortId({ id, length = 12 }: { id: string; length?: number }) {
  return (
    <Typography component="span" sx={{ fontFamily: '"IBM Plex Mono", monospace', fontSize: 12.5 }} title={id}>
      {id.length > length ? id.slice(0, length) + '…' : id}
    </Typography>
  );
}
