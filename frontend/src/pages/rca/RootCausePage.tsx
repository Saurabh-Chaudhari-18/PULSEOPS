import { Link as RouterLink } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Box, Link, MenuItem, Paper, TextField, Typography } from '@mui/material';
import { incidentApi } from '../../api/endpoints';
import type { IncidentSummary } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar } from '../../components/FilterBar';
import { IncidentStatusLabel, SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { timeAgo } from '../../lib/format';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { tokens } from '../../theme';
import { Confidence } from '../incidents/RcaPanel';

function Row({ incident, orgId }: { incident: IncidentSummary; orgId: string }) {
  const analysis = useQuery({
    queryKey: ['analysis', orgId, incident.id],
    queryFn: () => incidentApi.analysis(orgId, incident.id),
  });
  const top = analysis.data?.hypotheses[0];
  return (
    <Box
      sx={{
        display: 'grid',
        gridTemplateColumns: { xs: '1fr', md: 'minmax(0, 1fr) minmax(0, 1.2fr)' },
        gap: 2,
        px: 2.5,
        py: 2,
        '& + &': { borderTop: 1, borderColor: 'divider' },
      }}
    >
      <Box sx={{ minWidth: 0 }}>
        <Box sx={{ display: 'flex', gap: 1.5, alignItems: 'center', mb: 0.5, flexWrap: 'wrap' }}>
          <SeverityLabel severity={incident.severity} />
          <IncidentStatusLabel status={incident.status} />
          <Typography variant="caption">{timeAgo(incident.detectedAt)}</Typography>
        </Box>
        <Link component={RouterLink} to={`/o/${orgId}/incidents/${incident.id}`} sx={{ fontWeight: 600 }}>
          {incident.title}
        </Link>
      </Box>
      <Box sx={{ minWidth: 0 }}>
        {analysis.isPending ? (
          <Typography variant="body2" color="text.secondary">
            Loading analysis…
          </Typography>
        ) : !top ? (
          <Typography variant="body2" color="text.secondary">
            Not analysed yet.
          </Typography>
        ) : (
          <>
            <Box sx={{ display: 'flex', gap: 1.5, alignItems: 'baseline', flexWrap: 'wrap' }}>
              <Typography variant="h4" sx={{ color: top.code === 'undetermined' ? tokens.muted : tokens.ink }}>
                {top.title}
              </Typography>
              <Confidence value={top.confidence} label={top.confidenceLabel} />
            </Box>
            <Typography variant="body2" sx={{ mt: 0.25 }}>
              {top.observations[0]}
            </Typography>
            {(analysis.data?.hypotheses.length ?? 0) > 1 && (
              <Typography variant="caption">
                {(analysis.data?.hypotheses.length ?? 1) - 1} other possible cause
                {(analysis.data?.hypotheses.length ?? 1) - 1 === 1 ? '' : 's'}
                {(analysis.data?.similarIncidents.length ?? 0) > 0
                  ? `, ${analysis.data?.similarIncidents.length} similar past incident${analysis.data?.similarIncidents.length === 1 ? '' : 's'}`
                  : ''}
              </Typography>
            )}
          </>
        )}
      </Box>
    </Box>
  );
}

export function RootCausePage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range } = useTimeRange();
  const [status, setStatus] = useUrlState('status', 'active');
  const incidents = useQuery({
    queryKey: ['incidents-rca', orgId, preset.key, status],
    queryFn: () => incidentApi.list(orgId, range(), { status }),
  });
  const list = incidents.data?.incidents.slice(0, 20) ?? [];
  return (
    <>
      <PageHeader
        title="Root cause analysis"
        description="The leading explanation for each incident, ranked by how much of the telemetry supports it. Open an incident for the evidence and the steps to confirm it."
      />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <TextField
          select
          value={status}
          onChange={(e) => setStatus(e.target.value)}
          sx={{ width: 170 }}
          aria-label="Status"
        >
          <MenuItem value="active">Active incidents</MenuItem>
          <MenuItem value="resolved">Resolved</MenuItem>
          <MenuItem value="all">All</MenuItem>
        </TextField>
      </FilterBar>
      {incidents.isError && <ErrorNotice error={incidents.error} onRetry={() => void incidents.refetch()} />}
      <Paper variant="outlined">
        {incidents.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading incidents" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title="No incidents to analyse">
            Incidents in the chosen period and status appear here with their likely cause.
          </EmptyState>
        ) : (
          list.map((i) => <Row key={i.id} incident={i} orgId={orgId} />)
        )}
      </Paper>
      {(incidents.data?.incidents.length ?? 0) > 20 && (
        <Typography variant="caption" component="p" sx={{ mt: 1 }}>
          Showing the 20 most recent. Narrow the period to see others.
        </Typography>
      )}
    </>
  );
}
