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
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Typography,
} from '@mui/material';
import { catalogApi, sloApi } from '../../api/endpoints';
import type { NotificationChannel, Slo, SloInput, SloObjective } from '../../api/types';
import { fmtMs } from '../../lib/numbers';
import { budgetAsTime, fmtTarget, TARGET_PRESETS } from '../../lib/slo';
import { useFormError } from '../../lib/useFormError';

const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];
const DEFAULT_THRESHOLDS = [100, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000];

/** Create or edit an SLO. The form reads as the objective it defines. */
export function SloDialog({
  orgId,
  slo,
  thresholds,
  windows,
  open,
  onClose,
  onSaved,
}: {
  orgId: string;
  slo: Slo | null;
  thresholds?: number[];
  windows?: number[];
  open: boolean;
  onClose: () => void;
  onSaved: (id: string) => void;
}) {
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    enabled: open,
    staleTime: 60_000,
  });
  const [name, setName] = useState(slo?.name ?? '');
  const [description, setDescription] = useState(slo?.description ?? '');
  const [serviceId, setServiceId] = useState(slo?.serviceId ?? '');
  const [objective, setObjective] = useState<SloObjective>(slo?.objective ?? 'availability');
  const [target, setTarget] = useState(String(slo?.targetPercent ?? 99.9));
  const [threshold, setThreshold] = useState(String(slo?.latencyThresholdMs ?? 500));
  const [windowDays, setWindowDays] = useState(String(slo?.windowDays ?? 30));
  const [endpoint, setEndpoint] = useState(Boolean(slo?.routeTemplate));
  const [method, setMethod] = useState(slo?.httpMethod ?? 'GET');
  const [route, setRoute] = useState(slo?.routeTemplate ?? '');
  const [busy, setBusy] = useState(false);
  const form = useFormError();

  const targetNumber = Number(target);
  const targetValid = Number.isFinite(targetNumber) && targetNumber >= 50 && targetNumber <= 99.999;
  const serviceList = (services.data?.content ?? []).filter((s) => s.status === 'ACTIVE' || s.id === serviceId);
  const thresholdList = (thresholds && thresholds.length > 0 ? thresholds : DEFAULT_THRESHOLDS).filter(
    (t) => t >= 10 && t <= 30_000,
  );

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    form.clear();
    const input: SloInput = {
      name: name.trim(),
      description: description.trim() || undefined,
      serviceId,
      objective,
      targetPercent: targetNumber,
      latencyThresholdMs: objective === 'latency' ? Number(threshold) : undefined,
      windowDays: Number(windowDays),
      httpMethod: endpoint ? method : undefined,
      routeTemplate: endpoint ? route.trim() : undefined,
    };
    try {
      const saved = slo ? await sloApi.update(orgId, slo.id, input) : await sloApi.create(orgId, input);
      onSaved(saved.slo.id);
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>{slo ? 'Edit SLO' : 'New service level objective'}</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <TextField
            label="Name"
            placeholder="Checkout availability"
            value={name}
            onChange={(e) => setName(e.target.value)}
            autoFocus
            required
          />
          <TextField
            select
            label="Service"
            value={serviceList.some((s) => s.id === serviceId) ? serviceId : ''}
            onChange={(e) => setServiceId(e.target.value)}
            required
          >
            {serviceList.length === 0 && (
              <MenuItem value="" disabled>
                No services yet
              </MenuItem>
            )}
            {serviceList.map((s) => (
              <MenuItem key={s.id} value={s.id}>
                {s.name}
                {s.projectName ? ` (${s.projectName})` : ''}
              </MenuItem>
            ))}
          </TextField>
          <Box>
            <Typography variant="body2" sx={{ mb: 0.75 }}>
              What counts as a good request
            </Typography>
            <ToggleButtonGroup
              exclusive
              size="small"
              value={objective}
              onChange={(_, v: SloObjective | null) => v && setObjective(v)}
              aria-label="Objective"
            >
              <ToggleButton value="availability">It succeeds (no 5xx)</ToggleButton>
              <ToggleButton value="latency">It is fast enough</ToggleButton>
            </ToggleButtonGroup>
          </Box>
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr' } }}>
            <TextField
              label="Target (%)"
              value={target}
              onChange={(e) => setTarget(e.target.value.replace(/[^0-9.]/g, ''))}
              error={target !== '' && !targetValid}
              helperText={
                targetValid
                  ? `Budget: ${budgetAsTime(targetNumber, Number(windowDays))} of full outage`
                  : 'From 50 to 99.999'
              }
              slotProps={{ htmlInput: { inputMode: 'decimal' } }}
            />
            <TextField select label="Over a rolling" value={windowDays} onChange={(e) => setWindowDays(e.target.value)}>
              {(windows ?? [7, 14, 28, 30]).map((d) => (
                <MenuItem key={d} value={String(d)}>
                  {d} days
                </MenuItem>
              ))}
            </TextField>
          </Box>
          <Box sx={{ display: 'flex', gap: 0.75, flexWrap: 'wrap', mt: -1 }}>
            {TARGET_PRESETS.map((p) => (
              <Button
                key={p}
                size="small"
                variant={targetNumber === p ? 'contained' : 'outlined'}
                onClick={() => setTarget(String(p))}
              >
                {fmtTarget(p)}
              </Button>
            ))}
          </Box>
          {objective === 'latency' && (
            <TextField
              select
              label="Fast enough means within"
              value={threshold}
              onChange={(e) => setThreshold(e.target.value)}
              helperText="Thresholds match PulseOps' latency buckets, so the count is exact."
            >
              {thresholdList.map((t) => (
                <MenuItem key={t} value={String(t)}>
                  {fmtMs(t)}
                </MenuItem>
              ))}
            </TextField>
          )}
          <FormControlLabel
            control={<Checkbox size="small" checked={endpoint} onChange={(e) => setEndpoint(e.target.checked)} />}
            label={<Typography variant="body2">Only one endpoint, not the whole service</Typography>}
          />
          {endpoint && (
            <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: '120px 1fr' }}>
              <TextField select label="Method" value={method} onChange={(e) => setMethod(e.target.value)}>
                {METHODS.map((m) => (
                  <MenuItem key={m} value={m}>
                    {m}
                  </MenuItem>
                ))}
              </TextField>
              <TextField
                label="Route"
                placeholder="/api/checkout"
                value={route}
                onChange={(e) => setRoute(e.target.value)}
                helperText="As shown under Endpoints, e.g. /orders/{id}"
              />
            </Box>
          )}
          <TextField
            label="Description (optional)"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            multiline
            minRows={2}
          />
          {targetValid && (
            <Typography variant="body2" color="text.secondary">
              {objective === 'latency'
                ? `${fmtTarget(targetNumber)} of requests finish within ${fmtMs(Number(threshold))}`
                : `${fmtTarget(targetNumber)} of requests succeed`}
              {` over ${windowDays} days.`}
            </Typography>
          )}
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button
            type="submit"
            variant="contained"
            disabled={busy || name.trim().length < 2 || !serviceId || !targetValid || (endpoint && !route.trim())}
          >
            {slo ? 'Save SLO' : 'Create SLO'}
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}

/** Adds the two burn-rate alerts the SRE workbook recommends, with the channels chosen here. */
export function RecommendedAlertsDialog({
  orgId,
  sloId,
  channels,
  open,
  onClose,
  onSaved,
}: {
  orgId: string;
  sloId: string;
  channels: NotificationChannel[];
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [channelIds, setChannelIds] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const submit = async () => {
    setBusy(true);
    form.clear();
    try {
      await sloApi.recommendedAlerts(orgId, sloId, channelIds);
      onSaved();
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <DialogTitle>Add burn-rate alerts</DialogTitle>
      <DialogContent sx={{ display: 'grid', gap: 2 }}>
        {form.general && <Alert severity="error">{form.general}</Alert>}
        <Typography variant="body2">Two alert rules, as recommended by Google's SRE workbook:</Typography>
        <Box component="ul" sx={{ m: 0, pl: 2.5, display: 'grid', gap: 0.75 }}>
          <Typography component="li" variant="body2">
            <b>Fast burn</b> (high): the budget is spent 14.4 times too fast over 1 hour and the last 5 minutes. At that
            rate a 30-day budget is gone in about two days.
          </Typography>
          <Typography component="li" variant="body2">
            <b>Slow burn</b> (medium): 6 times too fast over 6 hours and the last 30 minutes; gone in about five days.
          </Typography>
        </Box>
        <Box>
          <Typography variant="h4" sx={{ mb: 0.5 }}>
            Notify
          </Typography>
          {channels.length === 0 ? (
            <Typography variant="body2" color="text.secondary">
              No channels yet: the alerts will appear in the alert history only. Add a channel under Alerts → Channels.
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
                      {c.name} ({c.type})
                    </Typography>
                  }
                />
              ))}
            </FormGroup>
          )}
        </Box>
      </DialogContent>
      <DialogActions sx={{ px: 3, pb: 2 }}>
        <Button onClick={onClose} disabled={busy}>
          Cancel
        </Button>
        <Button variant="contained" onClick={submit} disabled={busy}>
          Add alerts
        </Button>
      </DialogActions>
    </Dialog>
  );
}
