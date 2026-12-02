import { useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Box,
  Button,
  LinearProgress,
  Link,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import { replayApi } from '../../api/endpoints';
import type { ReplayRun } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { Signal } from '../../components/Signal';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { fmtSpan, isActive, replayOutcome, replayScope, replayStatusView } from '../../lib/replay';
import { ReplayDialog } from './ReplayDialog';

const DEFAULT_LIMITS = { minMinutes: 15, maxHours: 72, keep: 20 };

export function ReplaysPage() {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const [starting, setStarting] = useState(false);
  const list = useQuery({
    queryKey: ['replays', orgId],
    queryFn: () => replayApi.list(orgId),
    refetchInterval: (q) => (q.state.data?.replays.some(isActive) ? 2_000 : 30_000),
  });
  const runs = list.data?.replays ?? [];
  const limits = list.data?.limits ?? DEFAULT_LIMITS;
  const canRun = can(P.incidentManage);

  return (
    <>
      <PageHeader
        title="Replay"
        description="Run anomaly detection again over a past period of stored telemetry, as if it were arriving live. Find problems nobody was watching for, try another sensitivity, or check that detection still catches a known incident."
        actions={
          canRun && (
            <Button variant="contained" onClick={() => setStarting(true)}>
              Replay a past period
            </Button>
          )
        }
      />
      {list.error && <ErrorNotice error={list.error} onRetry={() => list.refetch()} />}
      {list.isLoading && <Loading label="Loading replays" />}
      {list.data && runs.length === 0 && (
        <Paper variant="outlined">
          <EmptyState
            title="No replays yet"
            action={
              canRun && (
                <Button variant="contained" onClick={() => setStarting(true)}>
                  Replay the last 3 hours
                </Button>
              )
            }
          >
            Live detection only looks at the last few minutes. A replay walks through a past period minute by minute,
            finds the anomalies and incidents detection would have reported, and analyses their likely causes. Nobody is
            notified, and live anomalies and incidents stay as they are.
          </EmptyState>
        </Paper>
      )}
      {runs.length > 0 && (
        <Paper variant="outlined">
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Period</TableCell>
                  <TableCell>What</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell>Result</TableCell>
                  <TableCell>Started</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {runs.map((r) => (
                  <ReplayRow key={r.id} run={r} orgId={orgId} onOpen={() => navigate(`/o/${orgId}/replays/${r.id}`)} />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          <Typography variant="caption" color="text.secondary" component="p" sx={{ px: 2, py: 1.25 }}>
            The newest {limits.keep} finished replays are kept.
          </Typography>
        </Paper>
      )}
      {starting && (
        <ReplayDialog
          orgId={orgId}
          limits={limits}
          open
          onClose={() => setStarting(false)}
          onStarted={(id) => {
            setStarting(false);
            navigate(`/o/${orgId}/replays/${id}`);
          }}
        />
      )}
    </>
  );
}

function ReplayRow({ run, orgId, onOpen }: { run: ReplayRun; orgId: string; onOpen: () => void }) {
  const view = replayStatusView[run.status];
  return (
    <TableRow hover sx={{ cursor: 'pointer' }} onClick={onOpen}>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>
        <Link
          component={RouterLink}
          to={`/o/${orgId}/replays/${run.id}`}
          onClick={(e) => e.stopPropagation()}
          fontWeight={600}
        >
          {formatDateTime(run.from)} – {formatDateTime(run.to)}
        </Link>
        <Typography variant="caption" component="div" color="text.secondary">
          {fmtSpan(run.minutesTotal)}, {run.sensitivity} sensitivity
        </Typography>
      </TableCell>
      <TableCell>{replayScope(run)}</TableCell>
      <TableCell sx={{ minWidth: 150 }}>
        <Signal health={view.health} label={view.label} live={run.status === 'running'} />
        {run.status === 'running' && (
          <LinearProgress
            variant="determinate"
            value={run.progress * 100}
            sx={{ mt: 0.75, height: 4, borderRadius: 2 }}
            aria-label="Progress"
          />
        )}
      </TableCell>
      <TableCell sx={{ maxWidth: 360 }}>
        <Typography variant="body2">{replayOutcome(run)}</Typography>
      </TableCell>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>
        <Box component="span" title={formatDateTime(run.createdAt)}>
          {timeAgo(run.createdAt)}
        </Box>
        {run.createdByName && (
          <Typography variant="caption" component="div" color="text.secondary">
            by {run.createdByName}
          </Typography>
        )}
      </TableCell>
    </TableRow>
  );
}
