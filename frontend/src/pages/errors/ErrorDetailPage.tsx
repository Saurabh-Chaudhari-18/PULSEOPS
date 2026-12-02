import { useState } from 'react';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Link,
  MenuItem,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import { errorApi, orgApi } from '../../api/endpoints';
import { errorMessage } from '../../api/client';
import type { ErrorIssueUpdate } from '../../api/types';
import { TimeSeriesChart } from '../../components/charts/TimeSeriesChart';
import { SERIES } from '../../components/charts/chartTheme';
import { CodeBlock } from '../../components/CodeBlock';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { Signal } from '../../components/Signal';
import { StatRow, StatTile } from '../../components/StatTile';
import { P, useOrg } from '../../layout/OrgContext';
import { issueHealth, issueStatusText, versionSpan } from '../../lib/errorIssues';
import { formatDateTime, timeAgo } from '../../lib/format';
import { fmtCount } from '../../lib/numbers';
import { fonts } from '../../theme';

export function ErrorDetailPage() {
  const { issueId = '' } = useParams();
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const queryClient = useQueryClient();
  const canTriage = can(P.incidentManage);
  const [busy, setBusy] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const detail = useQuery({
    queryKey: ['error-issue', orgId, issueId],
    queryFn: () => errorApi.get(orgId, issueId),
    refetchInterval: 60_000,
  });
  const members = useQuery({
    queryKey: ['members', orgId],
    queryFn: () => orgApi.members(orgId),
    enabled: canTriage,
    staleTime: 60_000,
  });

  const change = async (update: ErrorIssueUpdate) => {
    setBusy(true);
    setActionError(null);
    try {
      const next = await errorApi.update(orgId, issueId, update);
      queryClient.setQueryData(['error-issue', orgId, issueId], next);
      void queryClient.invalidateQueries({ queryKey: ['errors', orgId] });
    } catch (e) {
      setActionError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  if (detail.isLoading) return <Loading />;
  if (detail.error || !detail.data) return <ErrorNotice error={detail.error} onRetry={() => detail.refetch()} />;

  const d = detail.data;
  const i = d.issue;
  const versions = versionSpan(i.firstVersion, i.lastVersion);
  const rows = d.series.map((p) => ({ t: new Date(p.t).getTime(), n: p.occurrences }));
  const activeMembers = (members.data?.content ?? []).filter((m) => m.status === 'ACTIVE');

  return (
    <>
      <PageHeader
        above={
          <Link component={RouterLink} to={`/o/${orgId}/errors`} variant="body2">
            Errors
          </Link>
        }
        title={<Box sx={{ wordBreak: 'break-word' }}>{i.title}</Box>}
        description={
          <>
            {i.kind === 'exception' ? (i.exceptionType ?? 'Exception') : 'Error log line'} in{' '}
            <Link component={RouterLink} to={`/o/${orgId}/services/${i.serviceId}`}>
              {i.serviceName}
            </Link>
            {i.culprit && (
              <>
                {' at '}
                <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: '0.92em' }}>
                  {i.culprit}
                </Box>
              </>
            )}
          </>
        }
        actions={
          canTriage && (
            <>
              {i.status !== 'resolved' && (
                <Button variant="contained" disabled={busy} onClick={() => change({ status: 'resolved' })}>
                  Resolve
                </Button>
              )}
              {i.status === 'unresolved' && (
                <Button variant="outlined" disabled={busy} onClick={() => change({ status: 'ignored' })}>
                  Ignore
                </Button>
              )}
              {i.status !== 'unresolved' && (
                <Button variant="outlined" disabled={busy} onClick={() => change({ status: 'unresolved' })}>
                  Reopen
                </Button>
              )}
            </>
          )
        }
      />
      <Box sx={{ display: 'flex', gap: 3, alignItems: 'center', flexWrap: 'wrap', mb: 2 }}>
        <Signal health={issueHealth(i)} label={issueStatusText[i.status]} />
        {i.status === 'resolved' && i.resolvedAt && (
          <Typography variant="body2" color="text.secondary">
            Resolved {timeAgo(i.resolvedAt)}
            {d.resolvedByName ? ` by ${d.resolvedByName}` : ''}. It reopens by itself if it happens again.
          </Typography>
        )}
        {i.status === 'ignored' && (
          <Typography variant="body2" color="text.secondary">
            Ignored: still counted, but not listed as unresolved.
          </Typography>
        )}
        {canTriage && (
          <TextField
            select
            size="small"
            label="Assignee"
            value={i.assigneeId ?? ''}
            onChange={(e) => change(e.target.value ? { assigneeId: e.target.value } : { unassign: true })}
            sx={{ width: 220 }}
            disabled={busy}
            slotProps={{ select: { displayEmpty: true } }}
          >
            <MenuItem value="">Nobody</MenuItem>
            {activeMembers.map((m) => (
              <MenuItem key={m.userId} value={m.userId}>
                {m.fullName}
              </MenuItem>
            ))}
            {i.assigneeId && !activeMembers.some((m) => m.userId === i.assigneeId) && (
              <MenuItem value={i.assigneeId}>{i.assigneeName ?? 'Former member'}</MenuItem>
            )}
          </TextField>
        )}
        {!canTriage && i.assigneeName && <Typography variant="body2">Assigned to {i.assigneeName}</Typography>}
      </Box>
      {actionError && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {actionError}
        </Alert>
      )}
      {i.regressedAt && i.status === 'unresolved' && (
        <Alert severity="warning" variant="outlined" sx={{ mb: 2 }}>
          This issue was resolved and came back {timeAgo(i.regressedAt)}
          {i.regressions > 1 ? ` (${i.regressions} times so far)` : ''}. Check whether the fix reached every service
          instance{i.lastVersion ? `, and what changed in version ${i.lastVersion}` : ''}.
        </Alert>
      )}

      <StatRow>
        <StatTile label="Events, last 7 days" value={fmtCount(i.events)} detail={`${fmtCount(i.occurrences)} in all`} />
        <StatTile label="First seen" value={timeAgo(i.firstSeenAt)} detail={formatDateTime(i.firstSeenAt)} />
        <StatTile label="Last seen" value={timeAgo(i.lastSeenAt)} detail={formatDateTime(i.lastSeenAt)} />
        <StatTile
          label="Versions"
          value={versions ?? 'Unknown'}
          detail={versions ? 'First and latest version it happened in' : 'The service does not report service.version'}
        />
      </StatRow>

      <Box sx={{ mb: 3 }}>
        <TimeSeriesChart
          title="Events per hour, last 7 days"
          rows={rows}
          series={[{ key: 'n', label: 'Events', color: SERIES[0] }]}
          format={(v) => (v === null ? '—' : fmtCount(v))}
          height={170}
          emptyText="No events in the last 7 days."
        />
      </Box>

      {(d.sampleMessage || d.sampleStackTrace) && (
        <Panel
          title="Latest occurrence"
          actions={
            d.sampleTraceId && (
              <Button size="small" component={RouterLink} to={`/o/${orgId}/traces/${d.sampleTraceId}`}>
                Open its trace
              </Button>
            )
          }
        >
          {d.sampleMessage && (
            <Typography sx={{ mb: 1, wordBreak: 'break-word', whiteSpace: 'pre-wrap' }}>{d.sampleMessage}</Typography>
          )}
          {d.sampleStackTrace ? (
            <CodeBlock code={d.sampleStackTrace} label="Copy stack trace" />
          ) : (
            <Typography variant="body2" color="text.secondary">
              No stack trace was reported with this error.
            </Typography>
          )}
        </Panel>
      )}

      <Panel
        title="Recent occurrences"
        description="The newest error lines of this issue that are still kept (raw logs follow the retention period)."
        flush={d.occurrences.length > 0}
      >
        {d.occurrences.length === 0 ? (
          <Typography variant="body2" color="text.secondary">
            None kept: the log lines of this issue have passed their retention period.
          </Typography>
        ) : (
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Time</TableCell>
                  <TableCell>Message</TableCell>
                  <TableCell>Trace</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {d.occurrences.map((o, n) => (
                  <TableRow key={`${o.time}-${n}`}>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(o.time)}</TableCell>
                    <TableCell sx={{ wordBreak: 'break-word' }}>{o.message}</TableCell>
                    <TableCell>
                      {o.traceId ? (
                        <Link
                          component={RouterLink}
                          to={`/o/${orgId}/traces/${o.traceId}`}
                          sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}
                        >
                          {o.traceId.slice(0, 12)}…
                        </Link>
                      ) : (
                        '—'
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Panel>
    </>
  );
}
