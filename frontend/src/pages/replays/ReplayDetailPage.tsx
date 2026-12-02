import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  LinearProgress,
  Link,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import { replayApi } from '../../api/endpoints';
import type { ReplayAnomaly, ReplayIncident } from '../../api/types';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { Signal } from '../../components/Signal';
import { StatRow, StatTile } from '../../components/StatTile';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime } from '../../lib/format';
import { formatMetric, metricLabel } from '../../lib/metrics';
import {
  fmtRunTime,
  fmtSpan,
  isActive,
  replayOutcome,
  replayScope,
  replayStatusView,
  skippedText,
} from '../../lib/replay';
import { fonts } from '../../theme';
import { HypothesisCard } from '../incidents/RcaPanel';

function timeOnly(iso: string): string {
  return new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

function AnomalyTable({ anomalies, orgId }: { anomalies: ReplayAnomaly[]; orgId: string }) {
  return (
    <TableContainer>
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell>Detected</TableCell>
            <TableCell>Severity</TableCell>
            <TableCell>What changed</TableCell>
            <TableCell>Service</TableCell>
            <TableCell align="right">Observed</TableCell>
            <TableCell align="right">Usual</TableCell>
            <TableCell>Until</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {anomalies.map((a) => (
            <TableRow key={a.id}>
              <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>
                {timeOnly(a.detectedAt)}
              </TableCell>
              <TableCell>
                <SeverityLabel severity={a.severity} />
              </TableCell>
              <TableCell sx={{ maxWidth: 420 }}>
                <Typography variant="body2" fontWeight={600}>
                  {metricLabel[a.metric] ?? a.metric} {a.anomalyType === 'drop' ? 'dropped' : 'rose'}
                </Typography>
                {a.scope !== 'service' && (
                  <Typography variant="caption" component="div" sx={{ fontFamily: fonts.mono }}>
                    {a.scope}
                  </Typography>
                )}
                {a.reason && (
                  <Typography variant="body2" color="text.secondary">
                    {a.reason}
                  </Typography>
                )}
              </TableCell>
              <TableCell>
                <Link component={RouterLink} to={`/o/${orgId}/services/${a.serviceId}`}>
                  {a.serviceName}
                </Link>
              </TableCell>
              <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                {formatMetric(a.metric, a.observedValue)}
              </TableCell>
              <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                {formatMetric(a.metric, a.expectedValue)}
              </TableCell>
              <TableCell sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}>
                {a.endedAt ? timeOnly(a.lastSeenAt) : 'end of period'}
                {a.occurrences > 1 && (
                  <Typography variant="caption" component="div" color="text.secondary">
                    seen {a.occurrences} times
                  </Typography>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

function IncidentSection({ incident, orgId, index }: { incident: ReplayIncident; orgId: string; index: number }) {
  const [showAll, setShowAll] = useState(false);
  const hypotheses = showAll ? incident.hypotheses : incident.hypotheses.slice(0, 3);
  return (
    <Panel
      title={
        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.25, flexWrap: 'wrap' }}>
          <SeverityLabel severity={incident.severity} />
          <span>{incident.title}</span>
        </Box>
      }
      description={
        <>
          Incident {index + 1}: from {formatDateTime(incident.startedAt)}{' '}
          {incident.endedAt
            ? `to ${timeOnly(incident.endedAt)}`
            : 'until the end of the period (it had not recovered yet)'}
          , in {incident.projectName}: {incident.services.join(', ')}
        </>
      }
    >
      <Typography variant="h4" sx={{ mb: 0.5 }}>
        Likely causes
      </Typography>
      {incident.analysisError ? (
        <Alert severity="warning" variant="outlined">
          {incident.analysisError}
        </Alert>
      ) : (
        <>
          {incident.period && (
            <Typography variant="body2" color="text.secondary">
              Telemetry from {formatDateTime(incident.period.from)} to {timeOnly(incident.period.to)}, compared with the{' '}
              {fmtSpan(
                (Date.parse(incident.period.from) - Date.parse(incident.baseline?.from ?? incident.period.from)) /
                  60_000,
              )}{' '}
              before it.
            </Typography>
          )}
          {hypotheses.map((h, i) => (
            <HypothesisCard key={h.code + (h.serviceName ?? '') + i} h={h} orgId={orgId} rank={i} />
          ))}
          {incident.hypotheses.length > 3 && (
            <Button size="small" onClick={() => setShowAll(!showAll)}>
              {showAll ? 'Show the top 3 only' : `Show all ${incident.hypotheses.length} hypotheses`}
            </Button>
          )}
        </>
      )}
      <Typography variant="h4" sx={{ mt: 2.5, mb: 0.5 }}>
        {incident.anomalies.length === 1 ? 'The anomaly' : `The ${incident.anomalies.length} anomalies`}, in the order
        detection found them
      </Typography>
      <Box sx={{ mx: -2.5, mb: -2.5 }}>
        <AnomalyTable anomalies={incident.anomalies} orgId={orgId} />
      </Box>
    </Panel>
  );
}

export function ReplayDetailPage() {
  const { replayId = '' } = useParams();
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [deleting, setDeleting] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const detail = useQuery({
    queryKey: ['replay', orgId, replayId],
    queryFn: () => replayApi.get(orgId, replayId),
    refetchInterval: (q) => (q.state.data && isActive(q.state.data.replay) ? 1_500 : false),
  });

  if (detail.isLoading) return <Loading label="Loading the replay" />;
  if (detail.error || !detail.data) {
    return <ErrorNotice error={detail.error} onRetry={() => detail.refetch()} />;
  }
  const { replay: run, incidents, otherAnomalies, note } = detail.data;
  const view = replayStatusView[run.status];
  const s = run.summary;
  const skipped = skippedText(s?.skipReasons);
  const canManage = can(P.incidentManage);

  const cancel = async () => {
    setCancelling(true);
    try {
      await replayApi.cancel(orgId, run.id);
      await detail.refetch();
    } finally {
      setCancelling(false);
    }
  };

  return (
    <>
      <PageHeader
        above={
          <Link component={RouterLink} to={`/o/${orgId}/replays`} variant="body2">
            Replay
          </Link>
        }
        title={`${formatDateTime(run.from)} – ${formatDateTime(run.to)}`}
        description={`${replayScope(run)}, ${fmtSpan(run.minutesTotal)} replayed with ${run.sensitivity} sensitivity${
          run.createdByName ? `, started by ${run.createdByName}` : ''
        }.`}
        actions={
          canManage &&
          (isActive(run) ? (
            <Button variant="outlined" onClick={cancel} disabled={cancelling || run.cancelRequested}>
              {run.cancelRequested ? 'Stopping…' : 'Cancel replay'}
            </Button>
          ) : (
            <Button variant="outlined" color="error" onClick={() => setDeleting(true)}>
              Delete
            </Button>
          ))
        }
      />

      {isActive(run) && (
        <Panel>
          <Signal health={view.health} label={view.label} live={run.status === 'running'} />
          <LinearProgress
            variant={run.status === 'running' ? 'determinate' : 'indeterminate'}
            value={run.progress * 100}
            sx={{ my: 1.5, height: 6, borderRadius: 3 }}
            aria-label="Progress"
          />
          <Typography variant="body2" color="text.secondary">
            {replayOutcome(run)}. You can leave this page; the replay keeps running.
          </Typography>
        </Panel>
      )}
      {run.status === 'failed' && (
        <Alert severity="error" sx={{ mb: 3 }}>
          {run.error}
        </Alert>
      )}
      {run.status === 'cancelled' && (
        <Alert severity="info" variant="outlined" sx={{ mb: 3 }}>
          {replayOutcome(run)}
        </Alert>
      )}

      {run.status === 'done' && s && (
        <>
          <StatRow>
            <StatTile label="Incidents found" value={s.incidentsFound} />
            <StatTile label="Anomalies found" value={s.anomaliesFound} />
            <StatTile label="Minutes replayed" value={s.minutes} detail={`${s.services} services`} />
            <StatTile label="Took" value={fmtRunTime(s.durationMs)} detail={`${s.seriesEvaluated} series judged`} />
          </StatRow>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 3, maxWidth: '90ch' }}>
            {note}
            {skipped && ` ${s.seriesSkipped} series could not be judged at some minutes (${skipped}).`}
          </Typography>

          {incidents.length === 0 && otherAnomalies.length === 0 && (
            <Panel>
              <EmptyState title="Nothing unusual in this period">
                Every series stayed within its usual range at every minute. Try a higher sensitivity, or a period you
                know had a problem.
              </EmptyState>
            </Panel>
          )}
          {incidents.map((i, n) => (
            <IncidentSection key={i.id} incident={i} orgId={orgId} index={n} />
          ))}
          {otherAnomalies.length > 0 && (
            <Panel
              title="Anomalies that did not become an incident"
              description="One low or medium anomaly on its own stays an anomaly, as in live detection."
              flush
            >
              <AnomalyTable anomalies={otherAnomalies} orgId={orgId} />
            </Panel>
          )}
        </>
      )}

      <ConfirmDialog
        open={deleting}
        title="Delete this replay?"
        confirmLabel="Delete replay"
        destructive
        onClose={() => setDeleting(false)}
        onConfirm={async () => {
          await replayApi.remove(orgId, run.id);
          void queryClient.invalidateQueries({ queryKey: ['replays', orgId] });
          navigate(`/o/${orgId}/replays`);
        }}
      >
        The incidents and anomalies it found are deleted with it. The telemetry stays, so you can replay the period
        again.
      </ConfirmDialog>
    </>
  );
}
