import { useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import {
  Box,
  Button,
  Link,
  MenuItem,
  Paper,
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
import { errorApi } from '../../api/endpoints';
import type { ErrorIssue } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar } from '../../components/FilterBar';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { StatRow, StatTile } from '../../components/StatTile';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { issueBadge, sparkline } from '../../lib/errorIssues';
import { timeAgo } from '../../lib/format';
import { fmtCount } from '../../lib/numbers';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { fonts, tokens } from '../../theme';

/** 24 thin bars: when the issue happened within the period. */
export function Sparkline({ values, label }: { values: number[]; label: string }) {
  const heights = sparkline(values);
  return (
    <Box
      role="img"
      aria-label={label}
      sx={{ display: 'flex', alignItems: 'flex-end', gap: '2px', height: 24, width: 24 * 4 + 23 * 2 }}
    >
      {heights.map((h, i) => (
        <Box
          key={i}
          sx={{
            width: 4,
            height: `${Math.max(h > 0 ? 12 : 4, h * 100)}%`,
            bgcolor: h > 0 ? tokens.critical : tokens.rule,
            borderRadius: '1px',
            opacity: h > 0 ? 0.85 : 1,
          }}
        />
      ))}
    </Box>
  );
}

function Badge({ text }: { text: string }) {
  const regressed = text === 'Regressed';
  return (
    <Box
      component="span"
      sx={{
        display: 'inline-block',
        ml: 1,
        px: 0.75,
        borderRadius: 1,
        fontSize: 12,
        fontWeight: 600,
        color: regressed ? tokens.critical : tokens.cobalt,
        bgcolor: regressed ? '#FBEAE8' : tokens.cobaltSoft,
        verticalAlign: 'middle',
      }}
    >
      {text}
    </Box>
  );
}

const STATUS_TABS = [
  { value: 'unresolved', label: 'Unresolved' },
  { value: 'resolved', label: 'Resolved' },
  { value: 'ignored', label: 'Ignored' },
  { value: 'all', label: 'All' },
];

export function ErrorsPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const { preset, setPreset, range, refetchInterval } = useTimeRange();
  const [status, setStatus] = useUrlState('status', 'unresolved');
  const [serviceId, setServiceId] = useUrlState('service');
  const [sort, setSort] = useUrlState('sort', 'last_seen');
  const [search, setSearch] = useState('');
  const [query, setQuery] = useUrlState('q');
  const [page, setPage] = useState(0);

  const list = useQuery({
    queryKey: ['errors', orgId, preset.key, status, serviceId, sort, query, page],
    queryFn: () =>
      errorApi.list(orgId, {
        ...range(),
        status,
        serviceId: serviceId || undefined,
        q: query || undefined,
        sort,
        page,
      }),
    refetchInterval,
    placeholderData: keepPreviousData,
  });
  const data = list.data;
  const pages = data ? Math.ceil(data.total / data.size) : 0;

  return (
    <>
      <PageHeader
        title="Errors"
        description="Every error and exception your services report, grouped into issues: the same error from the same place is one issue, however often it happens."
      />
      {data && (
        <StatRow>
          <StatTile
            label="Unresolved issues"
            value={fmtCount(data.totals.unresolved)}
            detail={`Seen in the last ${preset.label}`}
          />
          <StatTile label="New issues" value={fmtCount(data.totals.newIssues)} detail="First seen in this period" />
          <StatTile label="Regressed" value={fmtCount(data.totals.regressed)} detail="Came back after being resolved" />
          <StatTile label="Error events" value={fmtCount(data.totals.events)} />
        </StatRow>
      )}
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <ServiceSelect
          orgId={orgId}
          value={serviceId}
          onChange={(v) => {
            setServiceId(v);
            setPage(0);
          }}
        />
        <TextField select value={sort} onChange={(e) => setSort(e.target.value)} sx={{ width: 190 }} aria-label="Sort">
          <MenuItem value="last_seen">Most recent</MenuItem>
          <MenuItem value="events">Most events</MenuItem>
          <MenuItem value="first_seen">Newest issues</MenuItem>
        </TextField>
        <Box
          component="form"
          onSubmit={(e) => {
            e.preventDefault();
            setQuery(search.trim());
            setPage(0);
          }}
        >
          <TextField
            placeholder="Search type, message or place"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            sx={{ width: 280 }}
            aria-label="Search issues"
          />
        </Box>
      </FilterBar>
      {list.error && <ErrorNotice error={list.error} onRetry={() => list.refetch()} />}
      <Paper variant="outlined">
        <Tabs
          value={status}
          onChange={(_, v: string) => {
            setStatus(v);
            setPage(0);
          }}
          sx={{ px: 1.5, borderBottom: 1, borderColor: 'divider' }}
        >
          {STATUS_TABS.map((t) => (
            <Tab key={t.value} value={t.value} label={t.label} />
          ))}
        </Tabs>
        {list.isLoading && <Loading />}
        {data && data.issues.length === 0 && (
          <EmptyState title={status === 'unresolved' ? 'No unresolved errors in this period' : 'No issues here'}>
            {status === 'unresolved'
              ? 'Errors appear here as soon as a service reports an exception, an ERROR log line or a REST error event.'
              : 'Try another period or status.'}
          </EmptyState>
        )}
        {data && data.issues.length > 0 && (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Issue</TableCell>
                  <TableCell sx={{ display: { xs: 'none', md: 'table-cell' } }}>When</TableCell>
                  <TableCell align="right">Events</TableCell>
                  <TableCell>Last seen</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.issues.map((i) => (
                  <IssueRow
                    key={i.id}
                    issue={i}
                    orgId={orgId}
                    from={data.from}
                    onOpen={() => navigate(`/o/${orgId}/errors/${i.id}`)}
                  />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        {pages > 1 && (
          <Box sx={{ display: 'flex', gap: 1, alignItems: 'center', justifyContent: 'flex-end', p: 1.5 }}>
            <Typography variant="body2" color="text.secondary">
              Page {page + 1} of {pages}
            </Typography>
            <Button size="small" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
              Previous
            </Button>
            <Button size="small" disabled={page + 1 >= pages} onClick={() => setPage((p) => p + 1)}>
              Next
            </Button>
          </Box>
        )}
      </Paper>
    </>
  );
}

function IssueRow({
  issue,
  orgId,
  from,
  onOpen,
}: {
  issue: ErrorIssue;
  orgId: string;
  from: string;
  onOpen: () => void;
}) {
  const badge = issueBadge(issue, from);
  return (
    <TableRow hover sx={{ cursor: 'pointer' }} onClick={onOpen}>
      <TableCell sx={{ minWidth: 300, maxWidth: 640 }}>
        <Box>
          <Link
            component={RouterLink}
            to={`/o/${orgId}/errors/${issue.id}`}
            onClick={(e) => e.stopPropagation()}
            fontWeight={600}
            sx={{ wordBreak: 'break-word' }}
          >
            {issue.title}
          </Link>
          {badge && <Badge text={badge} />}
        </Box>
        {issue.culprit && (
          <Typography
            variant="body2"
            color="text.secondary"
            sx={{ fontFamily: fonts.mono, fontSize: 12.5, wordBreak: 'break-all' }}
          >
            {issue.culprit}
          </Typography>
        )}
        <Typography variant="caption" color="text.secondary">
          {issue.serviceName}
          {issue.lastVersion ? `, version ${issue.lastVersion}` : ''}
          {issue.assigneeName ? `, assigned to ${issue.assigneeName}` : ''}
        </Typography>
      </TableCell>
      <TableCell sx={{ display: { xs: 'none', md: 'table-cell' } }}>
        <Sparkline values={issue.trend} label={`${issue.events} events in the period`} />
      </TableCell>
      <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
        {fmtCount(issue.events)}
        <Typography variant="caption" component="div" color="text.secondary">
          {fmtCount(issue.occurrences)} in all
        </Typography>
      </TableCell>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>
        {timeAgo(issue.lastSeenAt)}
        <Typography variant="caption" component="div" color="text.secondary">
          first {timeAgo(issue.firstSeenAt)}
        </Typography>
      </TableCell>
    </TableRow>
  );
}
