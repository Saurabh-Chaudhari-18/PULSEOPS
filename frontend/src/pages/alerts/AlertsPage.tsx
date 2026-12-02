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
  Switch,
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
import AddIcon from '@mui/icons-material/Add';
import { errorMessage } from '../../api/client';
import { alertApi } from '../../api/endpoints';
import type { AlertRule, Delivery, NotificationChannel } from '../../api/types';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar, LoadMore } from '../../components/FilterBar';
import { SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { Signal } from '../../components/Signal';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { ChannelDialog, RuleDialog } from './AlertDialogs';
import { describeRule } from './alertMeta';

function DeliveryLine({ d }: { d: Delivery }) {
  const health = d.status === 'sent' ? 'ok' : d.status === 'failed' ? 'critical' : 'watch';
  const text =
    d.status === 'sent'
      ? 'delivered'
      : d.status === 'failed'
        ? `failed after ${d.attempts} attempt${d.attempts === 1 ? '' : 's'}`
        : 'waiting';
  return (
    <Box>
      <Signal health={health} label={`${d.channelName ?? d.channelType} (${d.kind}): ${text}`} />
      {d.error && (
        <Typography variant="caption" component="div" sx={{ pl: 2 }}>
          {d.error}
        </Typography>
      )}
    </Box>
  );
}

function History({ orgId }: { orgId: string }) {
  const { preset, setPreset, range } = useTimeRange();
  const [state, setState] = useUrlState('state', 'all');
  const events = useInfiniteQuery({
    queryKey: ['alert-events', orgId, preset.key, state],
    queryFn: ({ pageParam }) => alertApi.events(orgId, range(), state, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    refetchInterval: 60_000,
  });
  const status = useQuery({
    queryKey: ['alert-status', orgId],
    queryFn: () => alertApi.status(orgId),
    refetchInterval: 60_000,
  });
  const list = events.data?.pages.flatMap((p) => p.events) ?? [];
  return (
    <>
      {status.data && !status.data.enabled && (
        <Alert severity="info" variant="outlined" sx={{ mb: 2 }}>
          Alert evaluation is switched off on this server.
        </Alert>
      )}
      {status.data?.lastError && (
        <Alert severity="warning" variant="outlined" sx={{ mb: 2 }}>
          The last evaluation failed: {status.data.lastError}
        </Alert>
      )}
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <TextField
          select
          value={state}
          onChange={(e) => setState(e.target.value)}
          sx={{ width: 160 }}
          aria-label="State"
        >
          <MenuItem value="all">All alerts</MenuItem>
          <MenuItem value="firing">Firing</MenuItem>
          <MenuItem value="resolved">Recovered</MenuItem>
        </TextField>
        {status.data?.lastSuccessAt && (
          <Typography variant="body2" color="text.secondary">
            Rules checked {timeAgo(status.data.lastSuccessAt)}
          </Typography>
        )}
      </FilterBar>
      {events.isError && <ErrorNotice error={events.error} onRetry={() => void events.refetch()} />}
      <Paper variant="outlined">
        {events.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading alerts" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title="No alerts in this period">Alerts appear here when a rule's condition is met.</EmptyState>
        ) : (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>State</TableCell>
                  <TableCell>Alert</TableCell>
                  <TableCell>Started</TableCell>
                  <TableCell>Notifications</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {list.map((e) => (
                  <TableRow key={e.id}>
                    <TableCell>
                      {e.state === 'firing' ? (
                        <Signal health="critical" label="Firing" live />
                      ) : (
                        <Signal health="ok" label="Recovered" />
                      )}
                    </TableCell>
                    <TableCell sx={{ maxWidth: 460 }}>
                      <Box sx={{ display: 'flex', gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                        <Typography variant="h4">{e.ruleName}</Typography>
                        <SeverityLabel severity={e.severity} />
                      </Box>
                      <Typography variant="body2">{e.message}</Typography>
                      {e.incidentId ? (
                        <Link component={RouterLink} to={`/o/${orgId}/incidents/${e.incidentId}`} variant="caption">
                          Open incident
                        </Link>
                      ) : (
                        e.serviceId && (
                          <Link component={RouterLink} to={`/o/${orgId}/services/${e.serviceId}`} variant="caption">
                            Open {e.serviceName}
                          </Link>
                        )
                      )}
                    </TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      {formatDateTime(e.startedAt)}
                      {e.resolvedAt && (
                        <Typography variant="caption" component="div">
                          recovered {formatDateTime(e.resolvedAt)}
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell>
                      {e.notifications.length === 0 ? (
                        <Typography variant="caption">No channels</Typography>
                      ) : (
                        e.notifications.map((d) => <DeliveryLine key={d.id} d={d} />)
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        <LoadMore
          show={!!events.hasNextPage}
          loading={events.isFetchingNextPage}
          onClick={() => void events.fetchNextPage()}
        />
      </Paper>
    </>
  );
}

function Rules({ orgId, canManage, channels }: { orgId: string; canManage: boolean; channels: NotificationChannel[] }) {
  const queryClient = useQueryClient();
  const rules = useQuery({ queryKey: ['alert-rules', orgId], queryFn: () => alertApi.rules(orgId) });
  const [editing, setEditing] = useState<AlertRule | 'new' | null>(null);
  const [deleting, setDeleting] = useState<AlertRule | null>(null);
  const [error, setError] = useState<unknown>(null);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: ['alert-rules', orgId] });

  const toggle = async (r: AlertRule) => {
    setError(null);
    try {
      await alertApi.updateRule(orgId, r.id, {
        name: r.name,
        description: r.description ?? undefined,
        metric: r.metric,
        operator: r.operator ?? undefined,
        threshold: r.threshold ?? undefined,
        windowSeconds: r.windowSeconds,
        severity: r.severity,
        enabled: !r.enabled,
        minRequests: r.minRequests,
        notifyOnResolve: r.notifyOnResolve,
        projectId: r.serviceId ? undefined : (r.projectId ?? undefined),
        serviceId: r.serviceId ?? undefined,
        channelIds: r.channels.map((c) => c.id),
      });
      refresh();
    } catch (e) {
      setError(e);
    }
  };

  return (
    <>
      {canManage && (
        <Box sx={{ mb: 2 }}>
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>
            New rule
          </Button>
        </Box>
      )}
      {error !== null && (
        <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>
          {errorMessage(error)}
        </Alert>
      )}
      {rules.isError && <ErrorNotice error={rules.error} onRetry={() => void rules.refetch()} />}
      <Paper variant="outlined">
        {rules.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading rules" />
          </Box>
        ) : rules.data && rules.data.length === 0 ? (
          <EmptyState
            title="No alert rules yet"
            action={
              canManage && (
                <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>
                  New rule
                </Button>
              )
            }
          >
            Rules turn thresholds you care about into notifications, for example a server error rate above 5% for 5
            minutes.
          </EmptyState>
        ) : (
          rules.data && (
            <TableContainer>
              <Table>
                <TableHead>
                  <TableRow>
                    <TableCell>On</TableCell>
                    <TableCell>Rule</TableCell>
                    <TableCell>Services</TableCell>
                    <TableCell>Notifies</TableCell>
                    <TableCell>Now</TableCell>
                    <TableCell />
                  </TableRow>
                </TableHead>
                <TableBody>
                  {rules.data.map((r) => (
                    <TableRow key={r.id}>
                      <TableCell>
                        <Switch
                          size="small"
                          checked={r.enabled}
                          disabled={!canManage}
                          onChange={() => void toggle(r)}
                          inputProps={{ 'aria-label': `Rule ${r.name} on` }}
                        />
                      </TableCell>
                      <TableCell sx={{ maxWidth: 380 }}>
                        <Box sx={{ display: 'flex', gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                          <Typography variant="h4">{r.name}</Typography>
                          <SeverityLabel severity={r.severity} />
                        </Box>
                        <Typography variant="body2">
                          {describeRule(r.metric, r.operator, r.threshold, r.windowSeconds)}
                        </Typography>
                      </TableCell>
                      <TableCell>
                        {r.sloName
                          ? `SLO: ${r.sloName}`
                          : (r.serviceName ?? (r.projectName ? `All of ${r.projectName}` : 'Every service'))}
                      </TableCell>
                      <TableCell>
                        {r.channels.length === 0 ? (
                          <Typography variant="caption">History only</Typography>
                        ) : (
                          r.channels.map((c) => c.name).join(', ')
                        )}
                      </TableCell>
                      <TableCell>
                        {r.firing > 0 ? (
                          <Signal health="critical" label={`${r.firing} firing`} />
                        ) : (
                          <Signal health="idle" label="Quiet" />
                        )}
                      </TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {canManage && (
                          <>
                            <Button size="small" onClick={() => setEditing(r)}>
                              Edit
                            </Button>
                            <Button size="small" color="error" onClick={() => setDeleting(r)}>
                              Delete
                            </Button>
                          </>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )
        )}
      </Paper>
      {editing !== null && (
        <RuleDialog
          key={editing === 'new' ? 'new' : editing.id}
          orgId={orgId}
          rule={editing === 'new' ? null : editing}
          channels={channels}
          open
          onClose={() => setEditing(null)}
          onSaved={() => {
            setEditing(null);
            refresh();
          }}
        />
      )}
      <ConfirmDialog
        open={!!deleting}
        title={`Delete "${deleting?.name}"?`}
        confirmLabel="Delete rule"
        destructive
        onClose={() => setDeleting(null)}
        onConfirm={async () => {
          if (deleting) await alertApi.deleteRule(orgId, deleting.id);
          refresh();
        }}
      >
        Its alert history is deleted with it.
      </ConfirmDialog>
    </>
  );
}

function Channels({
  orgId,
  canManage,
  channels,
  loading,
  refresh,
}: {
  orgId: string;
  canManage: boolean;
  channels: NotificationChannel[];
  loading: boolean;
  refresh: () => void;
}) {
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState<NotificationChannel | null>(null);
  const [result, setResult] = useState<{ channel: string; delivery: Delivery } | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [testing, setTesting] = useState<string | null>(null);

  return (
    <>
      {canManage && (
        <Box sx={{ mb: 2 }}>
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setAdding(true)}>
            New channel
          </Button>
        </Box>
      )}
      {result && (
        <Alert
          severity={result.delivery.status === 'sent' ? 'success' : 'error'}
          sx={{ mb: 2 }}
          onClose={() => setResult(null)}
        >
          {result.delivery.status === 'sent'
            ? `Test notification delivered to ${result.channel}.`
            : `Test notification to ${result.channel} failed: ${result.delivery.error ?? 'unknown error'}`}
        </Alert>
      )}
      {error !== null && (
        <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>
          {errorMessage(error)}
        </Alert>
      )}
      <Paper variant="outlined">
        {loading ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading channels" />
          </Box>
        ) : channels.length === 0 ? (
          <EmptyState title="No channels yet">
            Add an email address, a webhook or a Slack incoming webhook to receive alerts.
          </EmptyState>
        ) : (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>On</TableCell>
                  <TableCell>Channel</TableCell>
                  <TableCell>Destination</TableCell>
                  <TableCell>Last delivery</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {channels.map((c) => (
                  <TableRow key={c.id}>
                    <TableCell>
                      <Switch
                        size="small"
                        checked={c.enabled}
                        disabled={!canManage}
                        inputProps={{ 'aria-label': `Channel ${c.name} on` }}
                        onChange={async () => {
                          try {
                            await alertApi.updateChannel(orgId, c.id, { enabled: !c.enabled });
                            refresh();
                          } catch (e) {
                            setError(e);
                          }
                        }}
                      />
                    </TableCell>
                    <TableCell>
                      <Typography variant="h4">{c.name}</Typography>
                      <Typography variant="caption">
                        {c.type}, used by {c.rules} rule{c.rules === 1 ? '' : 's'}
                      </Typography>
                    </TableCell>
                    <TableCell sx={{ wordBreak: 'break-all' }}>{c.target}</TableCell>
                    <TableCell>
                      {c.lastDeliveryAt ? (
                        <Signal
                          health={c.lastDeliveryStatus === 'sent' ? 'ok' : 'critical'}
                          label={`${c.lastDeliveryStatus === 'sent' ? 'Delivered' : 'Failed'} ${timeAgo(c.lastDeliveryAt)}`}
                        />
                      ) : (
                        <Typography variant="caption">Never used</Typography>
                      )}
                    </TableCell>
                    <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                      {canManage && (
                        <>
                          <Button
                            size="small"
                            disabled={testing === c.id}
                            onClick={async () => {
                              setTesting(c.id);
                              setResult(null);
                              try {
                                const delivery = await alertApi.testChannel(orgId, c.id);
                                setResult({ channel: c.name, delivery });
                                refresh();
                              } catch (e) {
                                setError(e);
                              } finally {
                                setTesting(null);
                              }
                            }}
                          >
                            {testing === c.id ? 'Sending…' : 'Send test'}
                          </Button>
                          <Button size="small" color="error" onClick={() => setDeleting(c)}>
                            Delete
                          </Button>
                        </>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Paper>
      <ChannelDialog
        orgId={orgId}
        open={adding}
        onClose={() => setAdding(false)}
        onSaved={() => {
          setAdding(false);
          refresh();
        }}
      />
      <ConfirmDialog
        open={!!deleting}
        title={`Delete "${deleting?.name}"?`}
        confirmLabel="Delete channel"
        destructive
        onClose={() => setDeleting(null)}
        onConfirm={async () => {
          if (deleting) await alertApi.deleteChannel(orgId, deleting.id);
          refresh();
        }}
      >
        Rules that used it stop notifying it. Their alerts keep appearing in the history.
      </ConfirmDialog>
    </>
  );
}

export function AlertsPage() {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const queryClient = useQueryClient();
  const [tab, setTab] = useUrlState('tab', 'history');
  const canManage = can(P.alertManage);
  const channels = useQuery({ queryKey: ['alert-channels', orgId], queryFn: () => alertApi.channels(orgId) });
  const refreshChannels = () => {
    void queryClient.invalidateQueries({ queryKey: ['alert-channels', orgId] });
    void queryClient.invalidateQueries({ queryKey: ['alert-rules', orgId] });
  };
  return (
    <>
      <PageHeader
        title="Alerts"
        description="Rules that watch your services every minute and notify you when a threshold is crossed, and again when it recovers."
      />
      <Tabs
        value={tab}
        onChange={(_, v: string) => setTab(v)}
        sx={{ mb: 2.5, borderBottom: 1, borderColor: 'divider' }}
      >
        <Tab value="history" label="History" sx={{ textTransform: 'none' }} />
        <Tab value="rules" label="Rules" sx={{ textTransform: 'none' }} />
        <Tab value="channels" label="Channels" sx={{ textTransform: 'none' }} />
      </Tabs>
      {tab === 'history' && <History orgId={orgId} />}
      {tab === 'rules' && <Rules orgId={orgId} canManage={canManage} channels={channels.data ?? []} />}
      {tab === 'channels' && (
        <Channels
          orgId={orgId}
          canManage={canManage}
          channels={channels.data ?? []}
          loading={channels.isPending}
          refresh={refreshChannels}
        />
      )}
    </>
  );
}
