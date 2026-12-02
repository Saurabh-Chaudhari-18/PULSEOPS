import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  ListSubheader,
  MenuItem,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Typography,
} from '@mui/material';
import { catalogApi, replayApi } from '../../api/endpoints';
import type { ReplayInput, Sensitivity } from '../../api/types';
import { fmtSpan, fromLocalInput, PERIOD_PRESETS, periodProblem, toLocalInput } from '../../lib/replay';
import { useFormError } from '../../lib/useFormError';

type PresetKey = (typeof PERIOD_PRESETS)[number]['key'];

const SENSITIVITY_HELP: Record<Sensitivity, string> = {
  low: 'Only large changes: fewer findings, almost no noise.',
  medium: 'The same setting live detection uses by default.',
  high: 'Smaller changes too: more findings, some of them noise.',
};

/** Start a replay: what to replay, which period, and how sensitive detection should be. */
export function ReplayDialog({
  orgId,
  limits,
  open,
  onClose,
  onStarted,
}: {
  orgId: string;
  limits: { minMinutes: number; maxHours: number };
  open: boolean;
  onClose: () => void;
  onStarted: (id: string) => void;
}) {
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    enabled: open,
    staleTime: 60_000,
  });
  const [scope, setScope] = useState('');
  const [preset, setPreset] = useState<PresetKey>('3h');
  const [from, setFrom] = useState(() => toLocalInput(new Date(Date.now() - 3 * 3_600_000)));
  const [to, setTo] = useState(() => toLocalInput(new Date()));
  const [sensitivity, setSensitivity] = useState<Sensitivity>('medium');
  const [busy, setBusy] = useState(false);
  const form = useFormError();

  const active = (services.data?.content ?? []).filter((s) => s.status === 'ACTIVE');
  const projectNames = new Map<string, string>();
  active.forEach((s) => projectNames.set(s.projectId, s.projectName));
  const projects = [...projectNames.entries()].sort((a, b) => a[1].localeCompare(b[1]));

  const period = (): { from: Date | null; to: Date | null } => {
    const p = PERIOD_PRESETS.find((x) => x.key === preset);
    if (p && p.hours > 0) {
      const end = new Date();
      return { from: new Date(end.getTime() - p.hours * 3_600_000), to: end };
    }
    return { from: fromLocalInput(from), to: fromLocalInput(to) };
  };
  const chosen = period();
  const problem = periodProblem(chosen.from, chosen.to, limits);
  const minutes =
    chosen.from && chosen.to ? (Math.min(chosen.to.getTime(), Date.now()) - chosen.from.getTime()) / 60_000 : 0;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const { from: start, to: end } = period();
    if (!start || !end || problem) return;
    setBusy(true);
    form.clear();
    const input: ReplayInput = { from: start.toISOString(), to: end.toISOString(), sensitivity };
    if (scope.startsWith('p:')) input.projectId = scope.slice(2);
    if (scope.startsWith('s:')) input.serviceId = scope.slice(2);
    try {
      const run = await replayApi.create(orgId, input);
      onStarted(run.id);
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>Replay a past period</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2.25, pt: '8px !important' }}>
          <Typography color="text.secondary">
            Detection runs again over telemetry that is already stored, minute by minute, as if it were arriving now.
            What it finds is kept with the replay: nobody is notified and live incidents do not change.
          </Typography>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <TextField select label="What to replay" value={scope} onChange={(e) => setScope(e.target.value)}>
            <MenuItem value="">All applications</MenuItem>
            {projects.length > 0 && <ListSubheader>One application</ListSubheader>}
            {projects.map(([id, name]) => (
              <MenuItem key={`p:${id}`} value={`p:${id}`}>
                {name}, all services
              </MenuItem>
            ))}
            {active.length > 0 && <ListSubheader>One service</ListSubheader>}
            {active.map((s) => (
              <MenuItem key={`s:${s.id}`} value={`s:${s.id}`}>
                {s.name} ({s.projectName})
              </MenuItem>
            ))}
          </TextField>
          <Box>
            <Typography variant="body2" sx={{ mb: 0.75 }}>
              Period
            </Typography>
            <ToggleButtonGroup
              exclusive
              size="small"
              value={preset}
              onChange={(_, v: PresetKey | null) => v && setPreset(v)}
              aria-label="Period"
              sx={{ flexWrap: 'wrap' }}
            >
              {PERIOD_PRESETS.map((p) => (
                <ToggleButton key={p.key} value={p.key}>
                  {p.label}
                </ToggleButton>
              ))}
            </ToggleButtonGroup>
          </Box>
          {preset === 'custom' && (
            <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { sm: '1fr 1fr' } }}>
              <TextField
                type="datetime-local"
                label="From"
                value={from}
                onChange={(e) => setFrom(e.target.value)}
                slotProps={{ inputLabel: { shrink: true } }}
              />
              <TextField
                type="datetime-local"
                label="To"
                value={to}
                onChange={(e) => setTo(e.target.value)}
                slotProps={{ inputLabel: { shrink: true } }}
              />
            </Box>
          )}
          <Typography variant="body2" color={problem ? 'error' : 'text.secondary'} role={problem ? 'alert' : undefined}>
            {problem ??
              `${fmtSpan(minutes)} of telemetry, judged minute by minute. Between ${limits.minMinutes} minutes and ${limits.maxHours} hours at a time.`}
          </Typography>
          <TextField
            select
            label="Sensitivity"
            value={sensitivity}
            onChange={(e) => setSensitivity(e.target.value as Sensitivity)}
            helperText={SENSITIVITY_HELP[sensitivity]}
          >
            <MenuItem value="low">Low</MenuItem>
            <MenuItem value="medium">Medium</MenuItem>
            <MenuItem value="high">High</MenuItem>
          </TextField>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy || Boolean(problem)}>
            {busy ? 'Starting…' : 'Start replay'}
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}
