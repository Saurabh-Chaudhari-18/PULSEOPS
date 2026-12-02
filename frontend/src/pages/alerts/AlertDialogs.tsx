import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Checkbox,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  FormGroup,
  MenuItem,
  Switch,
  TextField,
  Typography,
} from '@mui/material';
import { alertApi, catalogApi, projectApi, sloApi } from '../../api/endpoints';
import type { AlertMetric, AlertRule, AlertRuleInput, NotificationChannel, Severity } from '../../api/types';
import { useFormError } from '../../lib/useFormError';
import { METRICS, OPERATORS } from './alertMeta';

export function RuleDialog({
  orgId,
  rule,
  channels,
  open,
  onClose,
  onSaved,
}: {
  orgId: string;
  rule: AlertRule | null;
  channels: NotificationChannel[];
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
}) {
  const projects = useQuery({
    queryKey: ['projects', orgId, 'ACTIVE', ''],
    queryFn: () => projectApi.list(orgId, 'ACTIVE'),
    enabled: open,
  });
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    enabled: open,
  });
  const slos = useQuery({
    queryKey: ['slos', orgId, ''],
    queryFn: () => sloApi.list(orgId),
    enabled: open,
  });
  const [sloId, setSloId] = useState(rule?.sloId ?? '');
  const [name, setName] = useState(rule?.name ?? '');
  const [metric, setMetric] = useState<AlertMetric>(rule?.metric ?? 'error_rate');
  const [operator, setOperator] = useState<string>(rule?.operator ?? METRICS.error_rate.defaultOperator);
  const [threshold, setThreshold] = useState(String(rule?.threshold ?? METRICS.error_rate.defaultThreshold));
  const [windowMinutes, setWindowMinutes] = useState(String((rule?.windowSeconds ?? 300) / 60));
  const [severity, setSeverity] = useState<Severity>(rule?.severity ?? 'high');
  const [scope, setScope] = useState(
    rule?.serviceId ? `s:${rule.serviceId}` : rule?.projectId ? `p:${rule.projectId}` : '',
  );
  const [minRequests, setMinRequests] = useState(String(rule?.minRequests ?? 20));
  const [channelIds, setChannelIds] = useState<string[]>(rule?.channels.map((c) => c.id) ?? []);
  const [notifyOnResolve, setNotifyOnResolve] = useState(rule?.notifyOnResolve ?? true);
  const [enabled, setEnabled] = useState(rule?.enabled ?? true);
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const meta = METRICS[metric];

  const chooseMetric = (m: AlertMetric) => {
    setMetric(m);
    setOperator(METRICS[m].defaultOperator);
    setThreshold(String(METRICS[m].defaultThreshold));
    if (m === 'slo_burn_rate') setWindowMinutes('60');
  };
  const burn = metric === 'slo_burn_rate';

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    form.clear();
    const input: AlertRuleInput = {
      name: name.trim(),
      metric,
      operator: meta.threshold ? operator : undefined,
      threshold: meta.threshold ? Number(threshold) : undefined,
      windowSeconds: Math.round(Number(windowMinutes) * 60),
      severity,
      enabled,
      minRequests: Number(minRequests) || 0,
      notifyOnResolve,
      projectId: !burn && scope.startsWith('p:') ? scope.slice(2) : undefined,
      serviceId: !burn && scope.startsWith('s:') ? scope.slice(2) : undefined,
      sloId: burn ? sloId : undefined,
      channelIds,
    };
    try {
      if (rule) await alertApi.updateRule(orgId, rule.id, input);
      else await alertApi.createRule(orgId, input);
      onSaved();
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>{rule ? 'Edit alert rule' : 'New alert rule'}</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <TextField
            label="Name"
            placeholder="Checkout errors"
            value={name}
            onChange={(e) => setName(e.target.value)}
            error={!!form.field('name')}
            helperText={form.field('name')}
            autoFocus
            required
          />
          <TextField
            select
            label="Alert when"
            value={metric}
            onChange={(e) => chooseMetric(e.target.value as AlertMetric)}
            helperText={meta.help}
          >
            {(Object.keys(METRICS) as AlertMetric[]).map((m) => (
              <MenuItem key={m} value={m}>
                {METRICS[m].label}
              </MenuItem>
            ))}
          </TextField>
          {meta.threshold && (
            <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: '1fr 1fr' }}>
              <TextField select label="Condition" value={operator} onChange={(e) => setOperator(e.target.value)}>
                {Object.entries(OPERATORS).map(([k, v]) => (
                  <MenuItem key={k} value={k}>
                    {v}
                  </MenuItem>
                ))}
              </TextField>
              <TextField
                label={`Threshold${meta.unit ? ` (${meta.unit})` : ''}`}
                value={threshold}
                onChange={(e) => setThreshold(e.target.value.replace(/[^0-9.]/g, ''))}
                slotProps={{ htmlInput: { inputMode: 'decimal' } }}
              />
            </Box>
          )}
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: '1fr 1fr' }}>
            {metric !== 'incident_opened' && (
              <TextField
                select
                label="Measured over"
                value={windowMinutes}
                onChange={(e) => setWindowMinutes(e.target.value)}
              >
                {[1, 5, 10, 15, 30, 60, 360, 1440].map((m) => (
                  <MenuItem key={m} value={String(m)}>
                    {m < 60 ? `${m} min` : `${m / 60} h`}
                  </MenuItem>
                ))}
              </TextField>
            )}
            <TextField
              select
              label={metric === 'incident_opened' ? 'Incidents at or above' : 'Severity'}
              value={severity}
              onChange={(e) => setSeverity(e.target.value as Severity)}
            >
              {['critical', 'high', 'medium', 'low'].map((s) => (
                <MenuItem key={s} value={s}>
                  {s[0].toUpperCase() + s.slice(1)}
                </MenuItem>
              ))}
            </TextField>
          </Box>
          {burn && (
            <TextField
              select
              label="SLO"
              value={(slos.data?.slos ?? []).some((o) => o.id === sloId) ? sloId : ''}
              onChange={(e) => setSloId(e.target.value)}
              helperText="Also checks a twelfth of the window, so the alert stops soon after the burning does."
              required
            >
              {(slos.data?.slos ?? []).length === 0 && (
                <MenuItem value="" disabled>
                  No SLOs yet: create one under Service levels
                </MenuItem>
              )}
              {(slos.data?.slos ?? []).map((o) => (
                <MenuItem key={o.id} value={o.id}>
                  {o.name} ({o.serviceName})
                </MenuItem>
              ))}
            </TextField>
          )}
          {!burn && (
            <TextField
              select
              label="Services"
              value={scope}
              onChange={(e) => setScope(e.target.value)}
              slotProps={{ select: { displayEmpty: true } }}
            >
              <MenuItem value="">Every service</MenuItem>
              {(projects.data?.content ?? []).map((p) => (
                <MenuItem key={p.id} value={`p:${p.id}`}>
                  All services of {p.name}
                </MenuItem>
              ))}
              {(services.data?.content ?? [])
                .filter((s) => s.status === 'ACTIVE')
                .map((s) => (
                  <MenuItem key={s.id} value={`s:${s.id}`}>
                    Only {s.name}
                  </MenuItem>
                ))}
            </TextField>
          )}
          {meta.traffic && (
            <TextField
              label="Minimum requests in the window"
              value={minRequests}
              onChange={(e) => setMinRequests(e.target.value.replace(/[^0-9]/g, ''))}
              helperText="Below this the rule does not judge, so a quiet period never fires or clears it."
            />
          )}
          <Box>
            <Typography variant="h4" sx={{ mb: 0.5 }}>
              Notify
            </Typography>
            {channels.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No channels yet: the alert will appear in the history only. Add a channel on the Channels tab.
              </Typography>
            ) : (
              <FormGroup>
                {channels.map((c) => (
                  <FormControlLabel
                    key={c.id}
                    control={
                      <Checkbox
                        size="small"
                        checked={channelIds.includes(c.id)}
                        onChange={(e) =>
                          setChannelIds((ids) => (e.target.checked ? [...ids, c.id] : ids.filter((x) => x !== c.id)))
                        }
                      />
                    }
                    label={
                      <Typography variant="body2">
                        {c.name} ({c.type}
                        {c.enabled ? '' : ', switched off'})
                      </Typography>
                    }
                  />
                ))}
              </FormGroup>
            )}
            <FormControlLabel
              control={
                <Switch size="small" checked={notifyOnResolve} onChange={(e) => setNotifyOnResolve(e.target.checked)} />
              }
              label={<Typography variant="body2">Also notify when it recovers</Typography>}
            />
            <FormControlLabel
              control={<Switch size="small" checked={enabled} onChange={(e) => setEnabled(e.target.checked)} />}
              label={<Typography variant="body2">Rule is on</Typography>}
            />
          </Box>
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy || name.trim().length < 2 || (burn && !sloId)}>
            {rule ? 'Save rule' : 'Create rule'}
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}

export function ChannelDialog({
  orgId,
  open,
  onClose,
  onSaved,
}: {
  orgId: string;
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [name, setName] = useState('');
  const [type, setType] = useState<'email' | 'webhook' | 'slack'>('email');
  const [target, setTarget] = useState('');
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    form.clear();
    try {
      await alertApi.createChannel(orgId, { name: name.trim(), type, target: target.trim() });
      setName('');
      setTarget('');
      onSaved();
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };
  const help = {
    email: 'Needs an SMTP server configured for PulseOps.',
    webhook: 'PulseOps sends a JSON POST for every alert and recovery. Must be https://.',
    slack: 'A Slack incoming-webhook URL (https://hooks.slack.com/services/…).',
  }[type];
  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>New notification channel</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <TextField
            label="Name"
            placeholder="On-call team"
            value={name}
            onChange={(e) => setName(e.target.value)}
            autoFocus
            required
          />
          <TextField
            select
            label="Type"
            value={type}
            onChange={(e) => setType(e.target.value as 'email' | 'webhook' | 'slack')}
          >
            <MenuItem value="email">Email</MenuItem>
            <MenuItem value="webhook">Webhook (JSON)</MenuItem>
            <MenuItem value="slack">Slack</MenuItem>
          </TextField>
          <TextField
            label={type === 'email' ? 'Email address' : 'URL'}
            value={target}
            onChange={(e) => setTarget(e.target.value)}
            helperText={form.field('target') ?? help}
            error={!!form.field('target')}
            required
          />
          {type !== 'email' && (
            <Typography variant="caption">
              After saving, only the host of the URL is shown, since webhook URLs usually contain a secret.
            </Typography>
          )}
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy || name.trim().length < 2 || !target.trim()}>
            Add channel
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}
