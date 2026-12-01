import { useState, type FormEvent, type ReactNode } from 'react';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Link,
  MenuItem,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Tabs,
  TextField,
  Typography,
} from '@mui/material';
import { errorMessage } from '../../api/client';
import { incidentApi, orgApi, type IncidentUpdate } from '../../api/endpoints';
import type { IncidentDetail, IncidentStatus, TimelineEvent } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { IncidentStatusLabel, SeverityLabel, statusLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { formatMetric, metricLabel } from '../../lib/metrics';
import { fmtMs, fmtPct } from '../../lib/numbers';
import { fonts, tokens } from '../../theme';
import { LogRow } from '../logs/LogsPage';
import { TraceTable } from '../traces/TracesPage';
import { RcaPanel } from './RcaPanel';

/** Moves the lifecycle allows from each status, as the buttons offered (backend: IncidentTransitions). */
const MOVES: Record<IncidentStatus, { to: IncidentStatus; label: string; primary?: boolean }[]> = {
  open: [
    { to: 'acknowledged', label: 'Acknowledge', primary: true },
    { to: 'investigating', label: 'Start investigating' },
    { to: 'resolved', label: 'Resolve' },
  ],
  investigating: [
    { to: 'resolved', label: 'Resolve', primary: true },
    { to: 'acknowledged', label: 'Mark acknowledged' },
  ],
  acknowledged: [
    { to: 'investigating', label: 'Start investigating', primary: true },
    { to: 'resolved', label: 'Resolve' },
  ],
  resolved: [
    { to: 'closed', label: 'Close', primary: true },
    { to: 'open', label: 'Reopen' },
  ],
  closed: [],
};

function describe(e: TimelineEvent): string {
  const d = e.details ?? {};
  switch (e.type) {
    case 'created':
      return d.source === 'manual' ? 'Reported the incident' : 'Opened the incident from correlated anomalies';
    case 'anomaly_linked':
      return `Linked a ${e.newValue ?? ''} anomaly`.replace('a  anomaly', 'an anomaly');
    case 'anomalies_recovered':
      return 'All linked anomalies recovered';
    case 'status_changed':
      return `Changed status from ${statusLabel[e.oldValue as IncidentStatus] ?? e.oldValue} to ${statusLabel[e.newValue as IncidentStatus] ?? e.newValue}`;
    case 'severity_changed':
      return `Changed severity from ${e.oldValue} to ${e.newValue}`;
    case 'assigned':
      return e.newValue ? 'Assigned the incident' : 'Removed the assignee';
    case 'comment_added':
      return 'Commented';
    case 'comment_deleted':
      return 'Deleted a comment';
    case 'recommendation_added': {
      const confidence = typeof d.confidence === 'number' ? ` (${Math.round(d.confidence * 100)}%)` : '';
      return `Root-cause analysis now leads with: ${String(d.title ?? e.newValue)}${confidence}`;
    }
    case 'resolved_notes_set':
      return 'Updated the resolution notes';
    case 'updated':
      return 'Edited the title or summary';
    default:
      return e.type.replace(/_/g, ' ');
  }
}

function ResolveDialog({
  open,
  onClose,
  onResolve,
}: {
  open: boolean;
  onClose: () => void;
  onResolve: (notes: string) => Promise<void>;
}) {
  const [notes, setNotes] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onResolve(notes.trim());
      setNotes('');
      onClose();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit}>
        <DialogTitle>Resolve incident</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>
            What fixed it? Notes are shown with similar incidents in the future, so the next person starts from your
            answer.
          </Typography>
          {error !== null && (
            <Alert severity="error" sx={{ mb: 2 }}>
              {errorMessage(error)}
            </Alert>
          )}
          <TextField
            label="Resolution notes"
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            multiline
            minRows={4}
            autoFocus
          />
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy}>
            Resolve incident
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}

function Evidence({ detail, orgId }: { detail: IncidentDetail; orgId: string }) {
  const [tab, setTab] = useState(0);
  const ev = detail.evidence;
  const tabs: { label: string; count: number; body: ReactNode }[] = [
    {
      label: 'Slowest traces',
      count: ev.slowestTraces.length,
      body: <TraceTable traces={ev.slowestTraces} orgId={orgId} />,
    },
    {
      label: 'Failing traces',
      count: ev.errorTraces.length,
      body: <TraceTable traces={ev.errorTraces} orgId={orgId} />,
    },
    {
      label: 'Warnings and errors',
      count: ev.logs.length,
      body: ev.logs.map((l) => <LogRow key={l.id} entry={l} orgId={orgId} />),
    },
    {
      label: 'Slowest statements',
      count: ev.slowestQueries.length,
      body: (
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Statement</TableCell>
                <TableCell align="right">Calls</TableCell>
                <TableCell align="right">p95</TableCell>
                <TableCell align="right">Share of time</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {ev.slowestQueries.map((q) => (
                <TableRow key={q.operation}>
                  <TableCell sx={{ fontFamily: fonts.mono, fontSize: 12.5, maxWidth: 560, wordBreak: 'break-all' }}>
                    {q.operation}
                  </TableCell>
                  <TableCell align="right">{q.calls}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: 600 }}>
                    {fmtMs(q.p95Ms)}
                  </TableCell>
                  <TableCell align="right">{fmtPct(q.shareOfTime)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      ),
    },
  ];
  return (
    <Panel
      title="Evidence"
      description={`Telemetry of the affected services from ${formatDateTime(ev.from)} to ${formatDateTime(ev.to)}.`}
      flush
    >
      <Tabs
        value={tab}
        onChange={(_, v: number) => setTab(v)}
        variant="scrollable"
        sx={{ px: 1.5, borderBottom: 1, borderColor: 'divider' }}
      >
        {tabs.map((t) => (
          <Tab key={t.label} label={`${t.label} (${t.count})`} sx={{ textTransform: 'none' }} />
        ))}
      </Tabs>
      {tabs[tab].count === 0 ? (
        <Typography variant="body2" color="text.secondary" sx={{ p: 2.5 }}>
          Nothing of this kind in the period.
        </Typography>
      ) : (
        tabs[tab].body
      )}
    </Panel>
  );
}

export function IncidentDetailPage() {
  const { incidentId = '' } = useParams();
  const { organization, can } = useOrg();
  const { user } = useAuth();
  const orgId = organization.id;
  const queryClient = useQueryClient();
  const canManage = can(P.incidentManage);
  const [resolving, setResolving] = useState(false);
  const [actionError, setActionError] = useState<unknown>(null);
  const [comment, setComment] = useState('');
  const [busy, setBusy] = useState(false);

  const detail = useQuery({
    queryKey: ['incident', orgId, incidentId],
    queryFn: () => incidentApi.get(orgId, incidentId),
    refetchInterval: 60_000,
  });
  const members = useQuery({ queryKey: ['members', orgId], queryFn: () => orgApi.members(orgId), enabled: canManage });

  const apply = async (update: IncidentUpdate) => {
    setActionError(null);
    setBusy(true);
    try {
      const next = await incidentApi.update(orgId, incidentId, update);
      queryClient.setQueryData(['incident', orgId, incidentId], next);
      void queryClient.invalidateQueries({ queryKey: ['incidents', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['nav-badges'] });
    } catch (e) {
      setActionError(e);
      throw e;
    } finally {
      setBusy(false);
    }
  };

  if (detail.isPending) return <Loading label="Loading incident" />;
  if (detail.isError) return <ErrorNotice error={detail.error} onRetry={() => void detail.refetch()} />;
  const d = detail.data;
  const i = d.incident;
  const activeMembers = (members.data?.content ?? []).filter((m) => m.status === 'ACTIVE');

  return (
    <>
      <PageHeader
        above={
          <Link component={RouterLink} to={`/o/${orgId}/incidents`} variant="body2">
            Incidents
          </Link>
        }
        title={i.title}
        description={
          <Box component="span" sx={{ display: 'inline-flex', gap: 1.5, alignItems: 'center', flexWrap: 'wrap' }}>
            <SeverityLabel severity={i.severity} />
            <IncidentStatusLabel status={i.status} />
            <span>
              {i.source === 'automatic' ? 'Opened automatically' : 'Reported'} {timeAgo(i.detectedAt)} (
              {formatDateTime(i.detectedAt)})
              {d.affectedServices.length > 0 ? `, affecting ${d.affectedServices.join(', ')}` : ''}
            </span>
          </Box>
        }
        actions={
          canManage &&
          MOVES[i.status].map((m) => (
            <Button
              key={m.to}
              variant={m.primary ? 'contained' : 'outlined'}
              disabled={busy}
              onClick={() =>
                m.to === 'resolved' ? setResolving(true) : void apply({ status: m.to }).catch(() => undefined)
              }
            >
              {m.label}
            </Button>
          ))
        }
      />
      {actionError !== null && (
        <Alert severity="error" sx={{ mb: 2 }} onClose={() => setActionError(null)}>
          {errorMessage(actionError)}
        </Alert>
      )}

      <Box sx={{ display: 'grid', gap: 3, gridTemplateColumns: { lg: 'minmax(0, 1fr) 300px' }, alignItems: 'start' }}>
        <Box sx={{ minWidth: 0 }}>
          {(i.summary || i.resolutionNotes) && (
            <Panel title="Summary">
              {i.summary && (
                <Typography component="div" sx={{ whiteSpace: 'pre-wrap' }}>
                  {i.summary}
                </Typography>
              )}
              {i.resolutionNotes && (
                <Alert severity="success" variant="outlined" sx={{ mt: i.summary ? 2 : 0 }}>
                  Resolution: {i.resolutionNotes}
                </Alert>
              )}
            </Panel>
          )}
          <RcaPanel orgId={orgId} incidentId={incidentId} canRun={canManage} />
          {d.anomalies.length > 0 && (
            <Panel title="Linked anomalies" flush>
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Severity</TableCell>
                      <TableCell>What changed</TableCell>
                      <TableCell align="right">Observed</TableCell>
                      <TableCell align="right">Usual</TableCell>
                      <TableCell>Status</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {d.anomalies.map((a) => (
                      <TableRow key={a.id}>
                        <TableCell>
                          <SeverityLabel severity={a.severity} />
                        </TableCell>
                        <TableCell>
                          <Typography variant="body2" sx={{ fontWeight: 600, color: tokens.ink }}>
                            {metricLabel[a.metric] ?? a.metric}, {a.serviceName}
                          </Typography>
                          {a.scope !== 'service' && (
                            <Typography variant="caption" sx={{ fontFamily: fonts.mono }}>
                              {a.scope}
                            </Typography>
                          )}
                        </TableCell>
                        <TableCell align="right" sx={{ fontWeight: 600 }}>
                          {formatMetric(a.metric, a.observed)}
                        </TableCell>
                        <TableCell align="right">{formatMetric(a.metric, a.expected)}</TableCell>
                        <TableCell>
                          {a.status === 'linked' ? 'Ongoing' : a.status === 'resolved' ? 'Recovered' : a.status}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </Panel>
          )}
          <Evidence detail={d} orgId={orgId} />

          <Panel title="Comments">
            {d.comments.length === 0 && (
              <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                No comments yet. Write down what you checked and what you found.
              </Typography>
            )}
            {d.comments.map((c) => (
              <Box key={c.id} sx={{ mb: 2 }}>
                <Box sx={{ display: 'flex', gap: 1, alignItems: 'baseline' }}>
                  <Typography variant="h4">{c.authorName}</Typography>
                  <Typography variant="caption">{formatDateTime(c.createdAt)}</Typography>
                  {c.authorId === user?.id && canManage && (
                    <Link
                      component="button"
                      variant="caption"
                      onClick={async () => {
                        try {
                          await incidentApi.deleteComment(orgId, incidentId, c.id);
                          void detail.refetch();
                        } catch (e) {
                          setActionError(e);
                        }
                      }}
                    >
                      Delete
                    </Link>
                  )}
                </Box>
                <Typography sx={{ whiteSpace: 'pre-wrap' }}>{c.body}</Typography>
              </Box>
            ))}
            {canManage && (
              <Box
                component="form"
                onSubmit={async (e: FormEvent) => {
                  e.preventDefault();
                  if (!comment.trim()) return;
                  try {
                    await incidentApi.comment(orgId, incidentId, comment.trim());
                    setComment('');
                    void detail.refetch();
                  } catch (err) {
                    setActionError(err);
                  }
                }}
                sx={{ display: 'grid', gap: 1 }}
              >
                <TextField
                  label="Add a comment"
                  value={comment}
                  onChange={(e) => setComment(e.target.value)}
                  multiline
                  minRows={2}
                />
                <Box>
                  <Button type="submit" variant="outlined" disabled={!comment.trim()}>
                    Post comment
                  </Button>
                </Box>
              </Box>
            )}
          </Panel>
        </Box>

        <Box sx={{ minWidth: 0 }}>
          <Panel title="Details">
            <Box sx={{ display: 'grid', gap: 2 }}>
              <TextField
                select
                label="Severity"
                value={i.severity}
                disabled={!canManage || busy}
                onChange={(e) => void apply({ severity: e.target.value }).catch(() => undefined)}
              >
                {['critical', 'high', 'medium', 'low'].map((s) => (
                  <MenuItem key={s} value={s}>
                    {s[0].toUpperCase() + s.slice(1)}
                  </MenuItem>
                ))}
              </TextField>
              <TextField
                select
                label="Assignee"
                value={i.assignedTo ?? ''}
                disabled={!canManage || busy}
                onChange={(e) =>
                  void apply(e.target.value ? { assigneeId: e.target.value } : { unassign: true }).catch(
                    () => undefined,
                  )
                }
                slotProps={{ select: { displayEmpty: true } }}
              >
                <MenuItem value="">Unassigned</MenuItem>
                {i.assignedTo && !activeMembers.some((m) => m.userId === i.assignedTo) && (
                  <MenuItem value={i.assignedTo}>{i.assigneeName}</MenuItem>
                )}
                {activeMembers.map((m) => (
                  <MenuItem key={m.userId} value={m.userId}>
                    {m.fullName}
                  </MenuItem>
                ))}
              </TextField>
              <Box
                component="dl"
                sx={{ m: 0, display: 'grid', gridTemplateColumns: 'auto 1fr', columnGap: 2, rowGap: 0.5 }}
              >
                {[
                  ['Project', i.projectName],
                  ['Detected', formatDateTime(i.detectedAt)],
                  ['Acknowledged', i.acknowledgedAt ? formatDateTime(i.acknowledgedAt) : '—'],
                  ['Resolved', i.resolvedAt ? formatDateTime(i.resolvedAt) : '—'],
                  ['Closed', i.closedAt ? formatDateTime(i.closedAt) : '—'],
                ].map(([k, v]) => (
                  <Box key={k} sx={{ display: 'contents' }}>
                    <Typography component="dt" variant="caption">
                      {k}
                    </Typography>
                    <Typography component="dd" variant="body2" sx={{ m: 0 }}>
                      {v}
                    </Typography>
                  </Box>
                ))}
              </Box>
            </Box>
          </Panel>
          <Panel title="Timeline">
            <Box component="ol" sx={{ m: 0, p: 0, listStyle: 'none' }}>
              {[...d.timeline].reverse().map((e) => (
                <Box
                  component="li"
                  key={e.id}
                  sx={{ pl: 2, pb: 1.5, borderLeft: `2px solid ${tokens.rule}`, position: 'relative' }}
                >
                  <Box
                    sx={{
                      position: 'absolute',
                      left: -5,
                      top: 6,
                      width: 8,
                      height: 8,
                      borderRadius: '50%',
                      bgcolor: e.actorId ? tokens.cobalt : tokens.muted,
                    }}
                  />
                  <Typography variant="body2" sx={{ color: tokens.ink }}>
                    {describe(e)}
                  </Typography>
                  <Typography variant="caption">
                    {e.actorName ?? 'PulseOps'}, {formatDateTime(e.at)}
                  </Typography>
                </Box>
              ))}
            </Box>
          </Panel>
        </Box>
      </Box>

      <ResolveDialog
        open={resolving}
        onClose={() => setResolving(false)}
        onResolve={(notes) => apply({ status: 'resolved', ...(notes ? { resolutionNotes: notes } : {}) })}
      />
    </>
  );
}
