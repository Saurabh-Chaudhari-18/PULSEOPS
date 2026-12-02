import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Link,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import { alertApi, sloApi } from '../../api/endpoints';
import type { SloDetail } from '../../api/types';
import { ChartGrid, TimeSeriesChart, type ChartRow } from '../../components/charts/TimeSeriesChart';
import { SERIES } from '../../components/charts/chartTheme';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { Signal } from '../../components/Signal';
import { StatRow, StatTile } from '../../components/StatTile';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime } from '../../lib/format';
import { fmtCount } from '../../lib/numbers';
import {
  budgetAsTime,
  burnAdvice,
  fmtBudget,
  fmtBurn,
  fmtExhaustion,
  fmtSli,
  fmtTarget,
  sloScope,
  sloStatusView,
} from '../../lib/slo';
import { RecommendedAlertsDialog, SloDialog } from './SloDialogs';

function windowText(seconds: number): string {
  return seconds % 3600 === 0 ? `${seconds / 3600} h` : `${seconds / 60} min`;
}

function rowsOf(detail: SloDetail): { budget: ChartRow[]; sli: ChartRow[] } {
  const target = detail.slo.targetPercent / 100;
  const budget = detail.series.map((p) => ({
    t: new Date(p.t).getTime(),
    left: p.budgetRemaining === null ? null : p.budgetRemaining * 100,
  }));
  const sli = detail.series.map((p) => ({
    t: new Date(p.t).getTime(),
    good: p.sli === null ? null : p.sli * 100,
    target: target * 100,
  }));
  return { budget, sli };
}

export function SloDetailPage() {
  const { sloId = '' } = useParams();
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [editing, setEditing] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [addingAlerts, setAddingAlerts] = useState(false);
  const detail = useQuery({
    queryKey: ['slo', orgId, sloId],
    queryFn: () => sloApi.get(orgId, sloId),
    refetchInterval: 60_000,
  });
  const channels = useQuery({
    queryKey: ['alert-channels', orgId],
    queryFn: () => alertApi.channels(orgId),
    enabled: addingAlerts,
  });
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ['slo', orgId, sloId] });
    queryClient.invalidateQueries({ queryKey: ['slos', orgId] });
    queryClient.invalidateQueries({ queryKey: ['alert-rules', orgId] });
  };

  if (detail.isLoading) return <Loading />;
  if (detail.error || !detail.data) return <ErrorNotice error={detail.error} onRetry={() => detail.refetch()} />;

  const { slo, alertRules } = detail.data;
  const h = slo.health;
  const view = sloStatusView[h.status];
  const rows = rowsOf(detail.data);
  const exhaustion = fmtExhaustion(h.hoursToExhaustion);
  const partialData =
    h.dataSince !== null && new Date(h.dataSince).getTime() - new Date(h.windowStart).getTime() > 24 * 3600_000;
  const stepText = detail.data.stepSeconds === 3600 ? 'hour' : '6 hours';

  return (
    <>
      <PageHeader
        above={
          <Link component={RouterLink} to={`/o/${orgId}/slos`} variant="body2">
            Service levels
          </Link>
        }
        title={slo.name}
        description={
          <>
            {slo.objectiveText} over a rolling {slo.windowDays} days, on{' '}
            <Link component={RouterLink} to={`/o/${orgId}/services/${slo.serviceId}`}>
              {slo.serviceName}
            </Link>{' '}
            ({slo.routeTemplate ? sloScope(slo.httpMethod, slo.routeTemplate) : 'all endpoints'}).
          </>
        }
        actions={
          can(P.projectManage) && (
            <>
              <Button variant="outlined" onClick={() => setEditing(true)}>
                Edit
              </Button>
              <Button color="error" onClick={() => setDeleting(true)}>
                Delete
              </Button>
            </>
          )
        }
      />
      <Box sx={{ mb: 2 }}>
        <Signal health={view.health} label={view.label} />
      </Box>
      {slo.description && (
        <Typography sx={{ mb: 2, maxWidth: '72ch' }} color="text.secondary">
          {slo.description}
        </Typography>
      )}
      {partialData && (
        <Alert severity="info" variant="outlined" sx={{ mb: 2 }}>
          Data starts {formatDateTime(h.dataSince)}, so the figures cover less than the full {slo.windowDays} days.
        </Alert>
      )}
      <StatRow>
        <StatTile
          label={`Good requests, last ${slo.windowDays} days`}
          value={fmtSli(h.sli)}
          detail={`Target ${fmtTarget(slo.targetPercent)}, from ${fmtCount(h.validRequests)} requests`}
        />
        <StatTile
          label="Error budget left"
          value={fmtBudget(h.budgetRemaining)}
          detail={
            h.validRequests === 0
              ? 'No requests yet'
              : `${fmtCount(h.badRequestsLeft)} more bad requests allowed (${fmtCount(h.badRequests)} so far)`
          }
        />
        <StatTile
          label="Burn rate"
          value={fmtBurn(h.burnRate1h)}
          detail={`Last hour. 6 h: ${fmtBurn(h.burnRate6h)}, 24 h: ${fmtBurn(h.burnRate24h)}`}
        />
        <StatTile
          label="Budget lasts"
          value={exhaustion ?? (h.status === 'breached' ? 'Spent' : 'Not burning')}
          detail={burnAdvice(h.burnRate1h, h.burnRate6h)}
        />
      </StatRow>

      <ChartGrid min={360}>
        <TimeSeriesChart
          title="Error budget left"
          rows={rows.budget}
          series={[{ key: 'left', label: 'Budget left', color: SERIES[0] }]}
          format={(v) => (v === null ? '—' : `${Math.round(v)}%`)}
          yDomain={['auto', 100]}
          guides={[{ y: 0, label: 'Budget spent' }]}
          emptyText="No requests in this window yet."
        />
        <TimeSeriesChart
          title={`Good requests per ${stepText}`}
          rows={rows.sli}
          series={[
            { key: 'good', label: 'Good requests', color: SERIES[0] },
            { key: 'target', label: 'Target', color: SERIES[1] },
          ]}
          format={(v) => (v === null ? '—' : `${v >= 99.99 ? v.toFixed(3) : v.toFixed(2)}%`)}
          yDomain={['auto', 100]}
          emptyText="No requests in this window yet."
        />
      </ChartGrid>

      <Panel
        title="Burn-rate alerts"
        description="Alert rules that fire when this objective spends its budget too fast."
        actions={
          can(P.alertManage) &&
          alertRules.length === 0 && (
            <Button variant="contained" size="small" onClick={() => setAddingAlerts(true)}>
              Add the recommended alerts
            </Button>
          )
        }
        flush={alertRules.length > 0}
      >
        {alertRules.length === 0 ? (
          <Typography variant="body2" color="text.secondary">
            No alerts yet. The recommended pair pages someone when the budget would be gone within about two days, and
            warns when it would be gone within about five. You can also create burn-rate rules under Alerts.
          </Typography>
        ) : (
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Rule</TableCell>
                  <TableCell>Fires at</TableCell>
                  <TableCell>Severity</TableCell>
                  <TableCell>State</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {alertRules.map((r) => (
                  <TableRow key={r.id}>
                    <TableCell>{r.name}</TableCell>
                    <TableCell>
                      {fmtBurn(r.burnRate)} over {windowText(r.windowSeconds)}
                    </TableCell>
                    <TableCell>
                      <SeverityLabel severity={r.severity} />
                    </TableCell>
                    <TableCell>{!r.enabled ? 'Off' : r.firing > 0 ? 'Firing' : 'Quiet'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Panel>

      <Panel title="How this is measured">
        <Typography variant="body2" sx={{ mb: 1 }}>
          {slo.objective === 'latency'
            ? 'A request is good when it finishes within the threshold, whatever its status.'
            : 'A request is good when it is not answered with a 5xx status. 4xx answers count as good: the service worked.'}{' '}
          The window ends at the last complete minute and moves forward every minute.
        </Typography>
        <Typography variant="body2">
          At {fmtTarget(slo.targetPercent)} over {slo.windowDays} days the error budget equals{' '}
          {budgetAsTime(slo.targetPercent, slo.windowDays)} of complete outage. A burn rate of 1× spends it exactly by
          the end of the window; 14.4× spends 2% of a 30-day budget every hour.
        </Typography>
      </Panel>

      {editing && (
        <SloDialog
          orgId={orgId}
          slo={slo}
          open
          onClose={() => setEditing(false)}
          onSaved={() => {
            setEditing(false);
            refresh();
          }}
        />
      )}
      {addingAlerts && (
        <RecommendedAlertsDialog
          orgId={orgId}
          sloId={slo.id}
          channels={channels.data ?? []}
          open
          onClose={() => setAddingAlerts(false)}
          onSaved={() => {
            setAddingAlerts(false);
            refresh();
          }}
        />
      )}
      <ConfirmDialog
        open={deleting}
        title={`Delete ${slo.name}?`}
        confirmLabel="Delete SLO"
        destructive
        onClose={() => setDeleting(false)}
        onConfirm={async () => {
          await sloApi.remove(orgId, slo.id);
          queryClient.invalidateQueries({ queryKey: ['slos', orgId] });
          queryClient.invalidateQueries({ queryKey: ['alert-rules', orgId] });
          navigate(`/o/${orgId}/slos`);
        }}
      >
        The objective and its burn-rate alert rules, with their history, are deleted. Request data is not affected.
      </ConfirmDialog>
    </>
  );
}
