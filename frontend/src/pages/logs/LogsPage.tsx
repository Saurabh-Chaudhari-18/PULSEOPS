import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { Box, InputAdornment, Link, MenuItem, Paper, TextField, Typography } from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import { exploreApi, type LogFilter } from '../../api/endpoints';
import type { LogEntry } from '../../api/types';
import { TimeSeriesChart, toRows } from '../../components/charts/TimeSeriesChart';
import { SERIES } from '../../components/charts/chartTheme';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar, LoadMore } from '../../components/FilterBar';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { Signal } from '../../components/Signal';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { formatDateTime } from '../../lib/format';
import { fmtCount } from '../../lib/numbers';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { fonts, tokens } from '../../theme';

const LEVELS = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'];

function levelHealth(level: string) {
  return level === 'ERROR' || level === 'FATAL' ? 'critical' : level === 'WARN' ? 'watch' : 'idle';
}

export function LogRow({ entry, orgId }: { entry: LogEntry; orgId: string }) {
  const [open, setOpen] = useState(false);
  const attributes = entry.attributes && Object.keys(entry.attributes).length > 0 ? entry.attributes : null;
  return (
    <Box sx={{ borderTop: 1, borderColor: 'divider', '&:first-of-type': { borderTop: 0 } }}>
      <Box
        component="button"
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        sx={{
          all: 'unset',
          boxSizing: 'border-box',
          width: '100%',
          display: 'grid',
          gridTemplateColumns: { xs: '1fr', md: '130px 90px 150px 1fr' },
          gap: { xs: 0.25, md: 1.5 },
          px: 2,
          py: 1,
          cursor: 'pointer',
          '&:hover': { bgcolor: tokens.paper },
          '&:focus-visible': { outline: `2px solid ${tokens.cobalt}`, outlineOffset: -2 },
        }}
      >
        <Typography variant="body2" sx={{ fontVariantNumeric: 'tabular-nums', color: tokens.muted }}>
          {formatDateTime(entry.occurredAt)}
        </Typography>
        <Signal health={levelHealth(entry.level)} label={entry.level} />
        <Typography variant="body2" noWrap>
          {entry.serviceName}
        </Typography>
        <Typography
          variant="body2"
          sx={{
            fontFamily: fonts.mono,
            fontSize: 12.5,
            color: tokens.ink,
            whiteSpace: open ? 'pre-wrap' : 'nowrap',
            overflow: 'hidden',
            textOverflow: 'ellipsis',
            wordBreak: 'break-word',
          }}
        >
          {entry.message}
        </Typography>
      </Box>
      {open && (
        <Box sx={{ px: 2, pb: 1.5, pl: { md: '388px' }, display: 'grid', gap: 0.5 }}>
          {entry.logger && (
            <Typography variant="caption">
              Logger{' '}
              <Box component="span" sx={{ fontFamily: fonts.mono }}>
                {entry.logger}
              </Box>
            </Typography>
          )}
          {entry.traceId && (
            <Typography variant="caption">
              Trace{' '}
              <Link component={RouterLink} to={`/o/${orgId}/traces/${entry.traceId}`} sx={{ fontFamily: fonts.mono }}>
                {entry.traceId}
              </Link>
            </Typography>
          )}
          {attributes && (
            <Box
              component="pre"
              sx={{ m: 0, fontFamily: fonts.mono, fontSize: 12, color: tokens.inkSoft, whiteSpace: 'pre-wrap' }}
            >
              {JSON.stringify(attributes, null, 2)}
            </Box>
          )}
        </Box>
      )}
    </Box>
  );
}

export function LogsPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range, refetchInterval } = useTimeRange();
  const [serviceId, setServiceId] = useUrlState('service');
  const [minLevel, setMinLevel] = useUrlState('level');
  const [traceId, setTraceId] = useUrlState('trace');
  const [q, setQ] = useState('');
  const query = q.trim();
  const filter: LogFilter = {
    serviceId: serviceId || undefined,
    minLevel: minLevel || undefined,
    q: query || undefined,
    traceId: traceId || undefined,
  };
  const key = [orgId, preset.key, serviceId, minLevel, query, traceId];

  const histogram = useQuery({
    queryKey: ['log-histogram', ...key],
    queryFn: () => exploreApi.histogram(orgId, range(), filter),
    refetchInterval,
    placeholderData: keepPreviousData,
  });
  const logs = useInfiniteQuery({
    queryKey: ['logs', ...key],
    queryFn: ({ pageParam }) => exploreApi.logs(orgId, range(), filter, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });

  const buckets = histogram.data?.buckets ?? [];
  const rows = toRows(buckets, {
    all: (b) => b.total,
    serious: (b) => (b.byLevel.WARN ?? 0) + (b.byLevel.ERROR ?? 0) + (b.byLevel.FATAL ?? 0),
  });
  const entries = logs.data?.pages.flatMap((p) => p.logs) ?? [];

  return (
    <>
      <PageHeader
        title="Logs"
        description="Log lines from every service, newest first. Messages were redacted when they arrived."
      />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <ServiceSelect orgId={orgId} value={serviceId} onChange={setServiceId} />
        <TextField
          select
          value={minLevel}
          onChange={(e) => setMinLevel(e.target.value)}
          sx={{ width: 170 }}
          slotProps={{ select: { displayEmpty: true } }}
          aria-label="Minimum level"
        >
          <MenuItem value="">All levels</MenuItem>
          {LEVELS.slice(1).map((l) => (
            <MenuItem key={l} value={l}>
              {l} and above
            </MenuItem>
          ))}
        </TextField>
        <TextField
          placeholder="Search messages"
          value={q}
          onChange={(e) => setQ(e.target.value)}
          sx={{ width: 240 }}
          slotProps={{
            input: {
              startAdornment: (
                <InputAdornment position="start">
                  <SearchIcon fontSize="small" />
                </InputAdornment>
              ),
            },
          }}
        />
        {traceId && (
          <Link component="button" variant="body2" onClick={() => setTraceId('')}>
            Showing trace {traceId.slice(0, 12)}… (show all)
          </Link>
        )}
      </FilterBar>

      <Box sx={{ mb: 2.5 }}>
        <TimeSeriesChart
          title="Log volume"
          rows={rows}
          series={[
            { key: 'all', label: 'All lines', color: SERIES[0] },
            { key: 'serious', label: 'Warnings and errors', color: SERIES[1] },
          ]}
          format={(v) => fmtCount(v)}
          height={150}
        />
      </Box>

      {logs.isError && <ErrorNotice error={logs.error} onRetry={() => void logs.refetch()} />}
      <Paper variant="outlined">
        {logs.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading logs" />
          </Box>
        ) : entries.length === 0 ? (
          <EmptyState title="No log lines match">
            Widen the period or remove a filter. Services send logs through the Java agent, OTLP or REST errors.
          </EmptyState>
        ) : (
          entries.map((e) => <LogRow key={e.id} entry={e} orgId={orgId} />)
        )}
        <LoadMore
          show={!!logs.hasNextPage}
          loading={logs.isFetchingNextPage}
          onClick={() => void logs.fetchNextPage()}
        />
      </Paper>
    </>
  );
}
