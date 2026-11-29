import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { useInfiniteQuery } from '@tanstack/react-query';
import {
  Box,
  FormControlLabel,
  InputAdornment,
  Link,
  MenuItem,
  Paper,
  Switch,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import { exploreApi } from '../../api/endpoints';
import type { TraceSummary } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar, LoadMore } from '../../components/FilterBar';
import { ShortId } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { Signal } from '../../components/Signal';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { formatDateTime } from '../../lib/format';
import { fmtMs } from '../../lib/numbers';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';

/** A compact trace table used here and in incident evidence. */
export function TraceTable({ traces, orgId }: { traces: TraceSummary[]; orgId: string }) {
  return (
    <TableContainer>
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell>Started</TableCell>
            <TableCell>Operation</TableCell>
            <TableCell>Service</TableCell>
            <TableCell align="right">Duration</TableCell>
            <TableCell align="right">Spans</TableCell>
            <TableCell>Result</TableCell>
            <TableCell>Trace</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {traces.map((t) => (
            <TableRow key={t.traceId} hover>
              <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(t.startTime)}</TableCell>
              <TableCell sx={{ maxWidth: 320 }}>
                <Link component={RouterLink} to={`/o/${orgId}/traces/${t.traceId}`} sx={{ fontWeight: 600 }}>
                  {t.entryName ?? t.rootName ?? '(unnamed)'}
                </Link>
                {!t.complete && (
                  <Typography variant="caption" component="div">
                    Root span not received
                  </Typography>
                )}
              </TableCell>
              <TableCell>
                {t.rootServiceName}
                {t.services > 1 && <Typography variant="caption"> +{t.services - 1}</Typography>}
              </TableCell>
              <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                {fmtMs(t.durationMs)}
              </TableCell>
              <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
                {t.spans}
              </TableCell>
              <TableCell>
                {t.errorSpans > 0 ? (
                  <Signal health="critical" label={`${t.errorSpans} failed`} />
                ) : (
                  <Signal health="ok" label="OK" />
                )}
              </TableCell>
              <TableCell>
                <ShortId id={t.traceId} />
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

export function TracesPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range } = useTimeRange();
  const [serviceId, setServiceId] = useUrlState('service');
  const [sort, setSort] = useUrlState('sort', 'recent');
  const [errorsOnly, setErrorsOnly] = useState(false);
  const [minDuration, setMinDuration] = useState('');
  const [name, setName] = useState('');
  const min = Number(minDuration) > 0 ? Number(minDuration) : undefined;

  const traces = useInfiniteQuery({
    queryKey: ['traces', orgId, preset.key, serviceId, sort, errorsOnly, min, name.trim()],
    queryFn: ({ pageParam }) =>
      exploreApi.traces(
        orgId,
        range(),
        { serviceId: serviceId || undefined, sort, errorsOnly, minDurationMs: min, name: name.trim() || undefined },
        pageParam,
      ),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });
  const list = traces.data?.pages.flatMap((p) => p.traces) ?? [];

  return (
    <>
      <PageHeader
        title="Distributed traces"
        description="Each trace follows one request through every service it touched."
      />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <ServiceSelect orgId={orgId} value={serviceId} onChange={setServiceId} />
        <TextField select value={sort} onChange={(e) => setSort(e.target.value)} sx={{ width: 160 }} aria-label="Order">
          <MenuItem value="recent">Newest first</MenuItem>
          <MenuItem value="slowest">Slowest first</MenuItem>
        </TextField>
        <TextField
          placeholder="Operation"
          value={name}
          onChange={(e) => setName(e.target.value)}
          sx={{ width: 200 }}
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
        <TextField
          placeholder="Min ms"
          value={minDuration}
          onChange={(e) => setMinDuration(e.target.value.replace(/[^0-9.]/g, ''))}
          sx={{ width: 110 }}
          slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': 'Minimum duration in milliseconds' } }}
        />
        <FormControlLabel
          control={<Switch size="small" checked={errorsOnly} onChange={(e) => setErrorsOnly(e.target.checked)} />}
          label={<Typography variant="body2">Failed only</Typography>}
        />
      </FilterBar>
      {traces.isError && <ErrorNotice error={traces.error} onRetry={() => void traces.refetch()} />}
      <Paper variant="outlined">
        {traces.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading traces" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title="No traces match">Widen the period or remove a filter.</EmptyState>
        ) : (
          <TraceTable traces={list} orgId={orgId} />
        )}
        <LoadMore
          show={!!traces.hasNextPage}
          loading={traces.isFetchingNextPage}
          onClick={() => void traces.fetchNextPage()}
        />
      </Paper>
    </>
  );
}
