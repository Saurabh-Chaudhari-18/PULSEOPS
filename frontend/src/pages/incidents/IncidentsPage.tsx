import { useState, type FormEvent } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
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
import AddIcon from '@mui/icons-material/Add';
import { catalogApi, incidentApi, projectApi } from '../../api/endpoints';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar, LoadMore } from '../../components/FilterBar';
import { IncidentStatusLabel, SeverityLabel } from '../../components/Labels';
import { PageHeader } from '../../components/PageHeader';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { useTimeRange } from '../../lib/timeRange';
import { useFormError } from '../../lib/useFormError';
import { useUrlState } from '../../lib/useUrlState';

const SEVERITIES = ['critical', 'high', 'medium', 'low'];

function CreateIncidentDialog({ orgId, open, onClose }: { orgId: string; open: boolean; onClose: () => void }) {
  const navigate = useNavigate();
  const projects = useQuery({
    queryKey: ['projects', orgId, 'ACTIVE', ''],
    queryFn: () => projectApi.list(orgId, 'ACTIVE'),
    enabled: open,
  });
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    enabled: open,
  });
  const [projectId, setProjectId] = useState('');
  const [serviceId, setServiceId] = useState('');
  const [title, setTitle] = useState('');
  const [summary, setSummary] = useState('');
  const [severity, setSeverity] = useState('high');
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const projectList = projects.data?.content ?? [];
  const chosenProject = projectId || projectList[0]?.id || '';
  const serviceList = (services.data?.content ?? []).filter(
    (s) => s.projectId === chosenProject && s.status === 'ACTIVE',
  );

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    form.clear();
    try {
      const created = await incidentApi.create(orgId, {
        projectId: chosenProject,
        serviceId: serviceId || undefined,
        title: title.trim(),
        summary: summary.trim() || undefined,
        severity,
      });
      onClose();
      navigate(`/o/${orgId}/incidents/${created.incident.id}`);
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={open} onClose={() => !busy && onClose()} maxWidth="sm" fullWidth>
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>Report an incident</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <TextField
            label="What is happening?"
            placeholder="Checkout page returns errors for some customers"
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            error={!!form.field('title')}
            helperText={form.field('title')}
            autoFocus
            required
          />
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { sm: '1fr 1fr' } }}>
            <TextField
              select
              label="Project"
              value={chosenProject}
              onChange={(e) => {
                setProjectId(e.target.value);
                setServiceId('');
              }}
            >
              {projectList.map((p) => (
                <MenuItem key={p.id} value={p.id}>
                  {p.name}
                </MenuItem>
              ))}
            </TextField>
            <TextField
              select
              label="Service (optional)"
              value={serviceId}
              onChange={(e) => setServiceId(e.target.value)}
              slotProps={{ select: { displayEmpty: true } }}
            >
              <MenuItem value="">Not specific</MenuItem>
              {serviceList.map((s) => (
                <MenuItem key={s.id} value={s.id}>
                  {s.name}
                </MenuItem>
              ))}
            </TextField>
          </Box>
          <TextField select label="Severity" value={severity} onChange={(e) => setSeverity(e.target.value)}>
            {SEVERITIES.map((s) => (
              <MenuItem key={s} value={s}>
                {s[0].toUpperCase() + s.slice(1)}
              </MenuItem>
            ))}
          </TextField>
          <TextField
            label="Details (optional)"
            value={summary}
            onChange={(e) => setSummary(e.target.value)}
            multiline
            minRows={3}
          />
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy || title.trim().length < 3 || !chosenProject}>
            Report incident
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}

export function IncidentsPage() {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range } = useTimeRange();
  const [status, setStatus] = useUrlState('status', 'active');
  const [severity, setSeverity] = useUrlState('severity');
  const [creating, setCreating] = useState(false);

  const incidents = useInfiniteQuery({
    queryKey: ['incidents', orgId, preset.key, status, severity],
    queryFn: ({ pageParam }) =>
      incidentApi.list(orgId, range(), { status, minSeverity: severity || undefined }, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    refetchInterval: 60_000,
  });
  const list = incidents.data?.pages.flatMap((p) => p.incidents) ?? [];

  return (
    <>
      <PageHeader
        title="Incidents"
        description="Problems to work on: opened automatically from related anomalies, or reported by your team."
        actions={
          can(P.incidentManage) && (
            <Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)}>
              Report incident
            </Button>
          )
        }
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
          <MenuItem value="active">Active</MenuItem>
          <MenuItem value="open">Open</MenuItem>
          <MenuItem value="investigating">Investigating</MenuItem>
          <MenuItem value="acknowledged">Acknowledged</MenuItem>
          <MenuItem value="resolved">Resolved</MenuItem>
          <MenuItem value="closed">Closed</MenuItem>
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
      </FilterBar>
      {incidents.isError && <ErrorNotice error={incidents.error} onRetry={() => void incidents.refetch()} />}
      <Paper variant="outlined">
        {incidents.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading incidents" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title={status === 'active' ? 'No active incidents' : 'No incidents match'}>
            {status === 'active' ? 'Nothing needs attention right now.' : 'Widen the period or change the filters.'}
          </EmptyState>
        ) : (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Severity</TableCell>
                  <TableCell>Incident</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell>Assignee</TableCell>
                  <TableCell>Detected</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {list.map((i) => (
                  <TableRow key={i.id} hover>
                    <TableCell>
                      <SeverityLabel severity={i.severity} />
                    </TableCell>
                    <TableCell sx={{ maxWidth: 520 }}>
                      <Link
                        component={RouterLink}
                        to={`/o/${orgId}/incidents/${i.id}`}
                        sx={{ fontWeight: 600, fontSize: 14 }}
                      >
                        {i.title}
                      </Link>
                      <Typography variant="caption" component="div">
                        {[
                          i.projectName,
                          i.serviceName,
                          i.source === 'automatic' ? `${i.anomalyCount} anomalies` : 'reported by a person',
                        ]
                          .filter(Boolean)
                          .join(', ')}
                      </Typography>
                    </TableCell>
                    <TableCell>
                      <IncidentStatusLabel status={i.status} />
                    </TableCell>
                    <TableCell>{i.assigneeName ?? <Typography variant="caption">Unassigned</Typography>}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      {formatDateTime(i.detectedAt)}
                      <Typography variant="caption" component="div">
                        {timeAgo(i.detectedAt)}
                      </Typography>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        <LoadMore
          show={!!incidents.hasNextPage}
          loading={incidents.isFetchingNextPage}
          onClick={() => void incidents.fetchNextPage()}
        />
      </Paper>
      <CreateIncidentDialog orgId={orgId} open={creating} onClose={() => setCreating(false)} />
    </>
  );
}
