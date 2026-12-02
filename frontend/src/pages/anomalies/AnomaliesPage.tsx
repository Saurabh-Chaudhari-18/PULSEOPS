import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Link,
  MenuItem,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import { anomalyApi } from '../../api/endpoints';
import type { Anomaly } from '../../api/types';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar, LoadMore } from '../../components/FilterBar';
import { SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { formatMetric, metricLabel } from '../../lib/metrics';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { fonts } from '../../theme';

const STATUS_TEXT: Record<string, string> = {
  open: 'Open',
  linked: 'In an incident',
  dismissed: 'Dismissed',
  resolved: 'Recovered',
};

function DetectionLine({ orgId }: { orgId: string }) {
  const status = useQuery({
    queryKey: ['detection-status', orgId],
    queryFn: () => anomalyApi.status(orgId),
    refetchInterval: 60_000,
  });
  const s = status.data;
  if (!s) return null;
  if (!s.enabled) {
    return (
      <Alert severity="info" variant="outlined" sx={{ mb: 2 }}>
        Anomaly detection is switched off on this server.
      </Alert>
    );
  }
  if (s.lastError) {
    return (
      <Alert severity="warning" variant="outlined" sx={{ mb: 2 }}>
        The last detection run failed: {s.lastError}. Detection needs the ML service to be running.
      </Alert>
    );
  }
  const skipped = Object.entries(s.skipReasons ?? {})
    .map(([r, n]) => `${n} ${r}`)
    .join(', ');
  return (
    <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
      Detection runs every minute{s.lastSuccessAt ? `, last ${timeAgo(s.lastSuccessAt)}` : ''}: {s.seriesEvaluated}{' '}
      series checked
      {s.seriesSkipped > 0 ? `, ${s.seriesSkipped} not judged yet (${skipped})` : ''}
      {s.seriesUsualForTimeOfDay ? `, ${s.seriesUsualForTimeOfDay} changed but are usual for this time of day` : ''}.
    </Typography>
  );
}

export function AnomaliesPage() {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const queryClient = useQueryClient();
  const { preset, setPreset, range } = useTimeRange();
  const [status, setStatus] = useUrlState('status', 'active');
  const [severity, setSeverity] = useUrlState('severity');
  const [serviceId, setServiceId] = useUrlState('service');
  const [dismissing, setDismissing] = useState<Anomaly | null>(null);

  const anomalies = useInfiniteQuery({
    queryKey: ['anomalies', orgId, preset.key, status, severity, serviceId],
    queryFn: ({ pageParam }) =>
      anomalyApi.list(
        orgId,
        range(),
        { status, minSeverity: severity || undefined, serviceId: serviceId || undefined },
        pageParam,
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    refetchInterval: 60_000,
  });
  const list = anomalies.data?.pages.flatMap((p) => p.anomalies) ?? [];

  return (
    <>
      <PageHeader
        title="Anomalies"
        description="Measurements that moved far from their own recent baseline. Related anomalies are grouped into incidents."
        actions={
          <Button component={RouterLink} to={`/o/${orgId}/replays`} variant="outlined">
            Replay a past period
          </Button>
        }
      />
      <DetectionLine orgId={orgId} />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <TextField
          select
          value={status}
          onChange={(e) => setStatus(e.target.value)}
          sx={{ width: 170 }}
          aria-label="Status"
        >
          <MenuItem value="active">Active</MenuItem>
          <MenuItem value="resolved">Recovered</MenuItem>
          <MenuItem value="dismissed">Dismissed</MenuItem>
          <MenuItem value="all">All</MenuItem>
        </TextField>
        <TextField
          select
          value={severity}
          onChange={(e) => setSeverity(e.target.value)}
          sx={{ width: 170 }}
          slotProps={{ select: { displayEmpty: true } }}
          aria-label="Minimum severity"
        >
          <MenuItem value="">Any severity</MenuItem>
          <MenuItem value="medium">Medium and above</MenuItem>
          <MenuItem value="high">High and above</MenuItem>
          <MenuItem value="critical">Critical only</MenuItem>
        </TextField>
        <ServiceSelect orgId={orgId} value={serviceId} onChange={setServiceId} />
      </FilterBar>
      {anomalies.isError && <ErrorNotice error={anomalies.error} onRetry={() => void anomalies.refetch()} />}
      <Paper variant="outlined">
        {anomalies.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading anomalies" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title={status === 'active' ? 'No active anomalies' : 'No anomalies match'}>
            {status === 'active'
              ? 'Every measured series is within its usual range.'
              : 'Widen the period or change the filters.'}
          </EmptyState>
        ) : (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Severity</TableCell>
                  <TableCell>What changed</TableCell>
                  <TableCell>Service</TableCell>
                  <TableCell align="right">Observed</TableCell>
                  <TableCell align="right">Usual</TableCell>
                  <TableCell>Detected</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {list.map((a) => (
                  <TableRow key={a.id}>
                    <TableCell>
                      <SeverityLabel severity={a.severity} />
                    </TableCell>
                    <TableCell sx={{ maxWidth: 420 }}>
                      <Typography variant="h4" component="div">
                        {metricLabel[a.metric] ?? a.metric} {a.type === 'drop' ? 'dropped' : 'rose'}
                      </Typography>
                      {a.scope !== 'service' && (
                        <Typography variant="caption" component="div" sx={{ fontFamily: fonts.mono }}>
                          {a.scope}
                        </Typography>
                      )}
                      {a.reason && <Typography variant="body2">{a.reason}</Typography>}
                    </TableCell>
                    <TableCell>
                      <Link component={RouterLink} to={`/o/${orgId}/services/${a.serviceId}`}>
                        {a.serviceName}
                      </Link>
                    </TableCell>
                    <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                      {formatMetric(a.metric, a.observed)}
                    </TableCell>
                    <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                      {formatMetric(a.metric, a.expected)}
                    </TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      {formatDateTime(a.detectedAt)}
                      {a.occurrences > 1 && (
                        <Typography variant="caption" component="div">
                          seen {a.occurrences} times
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell>{STATUS_TEXT[a.status] ?? a.status}</TableCell>
                    <TableCell align="right">
                      {(a.status === 'open' || a.status === 'linked') && can(P.incidentManage) && (
                        <Button size="small" onClick={() => setDismissing(a)}>
                          Dismiss
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        <LoadMore
          show={!!anomalies.hasNextPage}
          loading={anomalies.isFetchingNextPage}
          onClick={() => void anomalies.fetchNextPage()}
        />
      </Paper>
      <ConfirmDialog
        open={!!dismissing}
        title="Dismiss this anomaly?"
        confirmLabel="Dismiss anomaly"
        onClose={() => setDismissing(null)}
        onConfirm={async () => {
          if (dismissing) await anomalyApi.dismiss(orgId, dismissing.id);
          void queryClient.invalidateQueries({ queryKey: ['anomalies', orgId] });
          void queryClient.invalidateQueries({ queryKey: ['nav-badges'] });
        }}
      >
        It stops counting as active. If the same change continues, detection reports it again as a new anomaly.
      </ConfirmDialog>
    </>
  );
}
