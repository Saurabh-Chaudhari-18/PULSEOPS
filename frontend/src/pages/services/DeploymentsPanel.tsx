import { useState, type FormEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Collapse,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  IconButton,
  Link,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Tooltip,
  Typography,
} from '@mui/material';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { deploymentApi } from '../../api/endpoints';
import type { Deployment, DeploymentSource } from '../../api/types';
import { CodeBlock } from '../../components/CodeBlock';
import type { ChartMarker } from '../../components/charts/TimeSeriesChart';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { ErrorNotice } from '../../components/Feedback';
import { Panel } from '../../components/Panel';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDateTime, timeAgo } from '../../lib/format';
import { useFormError } from '../../lib/useFormError';
import { fonts, tokens } from '../../theme';

const SOURCE_LABEL: Record<DeploymentSource, string> = {
  detected: 'Detected from telemetry',
  api: 'Announced by a pipeline',
  manual: 'Recorded by a person',
};

/** Deployments of one service over the last 30 days, newest first; shared by the panel and the chart markers. */
export function useServiceDeployments(orgId: string, serviceId: string) {
  return useQuery({
    queryKey: ['deployments', orgId, serviceId],
    queryFn: () => deploymentApi.list(orgId, { serviceId, limit: 100 }),
    refetchInterval: 60_000,
  });
}

export function deploymentMarkers(deployments: Deployment[] | undefined): ChartMarker[] {
  return (deployments ?? []).map((d) => ({ t: new Date(d.deployedAt).getTime(), label: d.version }));
}

function RecordDialog({ serviceId, onClose }: { serviceId: string; onClose: () => void }) {
  const { organization } = useOrg();
  const queryClient = useQueryClient();
  const [version, setVersion] = useState('');
  const [environment, setEnvironment] = useState('');
  const [description, setDescription] = useState('');
  const [commitSha, setCommitSha] = useState('');
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    form.clear();
    try {
      await deploymentApi.record(organization.id, serviceId, {
        version: version.trim(),
        environment: environment.trim() || undefined,
        description: description.trim() || undefined,
        commitSha: commitSha.trim() || undefined,
      });
      await queryClient.invalidateQueries({ queryKey: ['deployments', organization.id, serviceId] });
      onClose();
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <Box component="form" onSubmit={submit} noValidate>
        <DialogTitle>Record a deployment</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {form.general && <Alert severity="error">{form.general}</Alert>}
          <Typography variant="body2" color="text.secondary">
            Records that a version went live now. Versions reported by OpenTelemetry are recorded automatically.
          </Typography>
          <TextField
            label="Version"
            value={version}
            onChange={(e) => setVersion(e.target.value)}
            required
            autoFocus
            error={!!form.field('version')}
            helperText={form.field('version') ?? 'For example 1.4.2 or a build number'}
          />
          <TextField
            label="Environment"
            value={environment}
            onChange={(e) => setEnvironment(e.target.value)}
            error={!!form.field('environment')}
            helperText={form.field('environment') ?? 'Optional, for example production'}
          />
          <TextField
            label="Commit"
            value={commitSha}
            onChange={(e) => setCommitSha(e.target.value)}
            error={!!form.field('commitSha')}
            helperText={form.field('commitSha') ?? 'Optional commit id'}
            slotProps={{ htmlInput: { style: { fontFamily: fonts.mono } } }}
          />
          <TextField
            label="What changed"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            multiline
            minRows={2}
            error={!!form.field('description')}
            helperText={form.field('description')}
          />
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={busy || version.trim().length === 0}>
            Record deployment
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  );
}

function pipelineSnippet(serviceName: string): string {
  const base = window.location.origin;
  return [
    `curl -X POST ${base}/api/v1/ingest/v1/deployments \\`,
    `  -H "X-PulseOps-Key: $PULSEOPS_INGEST_KEY" \\`,
    `  -H "Content-Type: application/json" \\`,
    `  -d '{"service":"${serviceName}","version":"'"$VERSION"'","environment":"production","commitSha":"'"$GIT_COMMIT"'"}'`,
  ].join('\n');
}

export function DeploymentsPanel({
  serviceId,
  serviceName,
  deployments,
}: {
  serviceId: string;
  serviceName: string;
  deployments: ReturnType<typeof useServiceDeployments>;
}) {
  const { organization, can } = useOrg();
  const queryClient = useQueryClient();
  const [recording, setRecording] = useState(false);
  const [removing, setRemoving] = useState<Deployment | null>(null);
  const [showAll, setShowAll] = useState(false);
  const [showSnippet, setShowSnippet] = useState(false);
  const canManage = can(P.projectManage);
  const rows = deployments.data?.deployments ?? [];
  const shown = showAll ? rows : rows.slice(0, 8);

  return (
    <Panel
      title="Deployments"
      description="Versions of this service over the last 30 days. They appear as dashed lines on the charts above, and root-cause analysis checks them when something goes wrong."
      flush
      actions={
        <Box sx={{ display: 'flex', gap: 1 }}>
          <Button size="small" onClick={() => setShowSnippet((v) => !v)}>
            {showSnippet ? 'Hide pipeline setup' : 'Announce from a pipeline'}
          </Button>
          {canManage && (
            <Button size="small" variant="outlined" onClick={() => setRecording(true)}>
              Record deployment
            </Button>
          )}
        </Box>
      }
    >
      <Collapse in={showSnippet}>
        <Box sx={{ px: 2, pb: 2 }}>
          <Typography variant="body2" sx={{ mb: 1 }}>
            Add this step after your deploy step. It uses the same integration key as your telemetry; PulseOps answers
            201 with the recorded deployment.
          </Typography>
          <CodeBlock code={pipelineSnippet(serviceName)} />
        </Box>
      </Collapse>
      {deployments.isError && (
        <Box sx={{ p: 2 }}>
          <ErrorNotice error={deployments.error} onRetry={() => void deployments.refetch()} />
        </Box>
      )}
      {rows.length === 0 && !deployments.isPending ? (
        <Typography variant="body2" color="text.secondary" sx={{ px: 2, pb: 2 }}>
          No deployments in the last 30 days. Set <Box component="code">service.version</Box> in your OpenTelemetry
          resource (for example <Box component="code">OTEL_RESOURCE_ATTRIBUTES=service.version=1.4.2</Box>) and each new
          version is recorded automatically.
        </Typography>
      ) : (
        <TableContainer>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Version</TableCell>
                <TableCell>When</TableCell>
                <TableCell>How it was recorded</TableCell>
                <TableCell>Environment</TableCell>
                <TableCell>Commit</TableCell>
                <TableCell>What changed</TableCell>
                {canManage && <TableCell align="right" />}
              </TableRow>
            </TableHead>
            <TableBody>
              {shown.map((d) => (
                <TableRow key={d.id}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>
                    <Box component="span" sx={{ fontFamily: fonts.mono, fontWeight: 600 }}>
                      {d.version}
                    </Box>
                    {d.previousVersion && d.previousVersion !== d.version && (
                      <Box component="span" sx={{ color: tokens.muted, fontSize: 12 }}>
                        {' '}
                        after {d.previousVersion}
                      </Box>
                    )}
                    {d.previousVersion === d.version && (
                      <Box component="span" sx={{ color: tokens.muted, fontSize: 12 }}>
                        {' '}
                        again
                      </Box>
                    )}
                  </TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>
                    <Tooltip title={formatDateTime(d.deployedAt)}>
                      <span>{timeAgo(d.deployedAt)}</span>
                    </Tooltip>
                  </TableCell>
                  <TableCell>{SOURCE_LABEL[d.source]}</TableCell>
                  <TableCell>{d.environment ?? '—'}</TableCell>
                  <TableCell sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                    {d.commitSha ? d.commitSha.slice(0, 12) : '—'}
                  </TableCell>
                  <TableCell sx={{ maxWidth: 320 }}>{d.description ?? ''}</TableCell>
                  {canManage && (
                    <TableCell align="right">
                      <IconButton
                        size="small"
                        aria-label={`Delete deployment ${d.version}`}
                        onClick={() => setRemoving(d)}
                      >
                        <DeleteOutlineIcon fontSize="small" />
                      </IconButton>
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {rows.length > 8 && (
        <Box sx={{ p: 1.5, textAlign: 'right' }}>
          <Link component="button" variant="body2" onClick={() => setShowAll((v) => !v)}>
            {showAll ? 'Show fewer' : `Show all ${rows.length}`}
          </Link>
        </Box>
      )}
      {recording && <RecordDialog serviceId={serviceId} onClose={() => setRecording(false)} />}
      <ConfirmDialog
        open={removing !== null}
        title={`Delete deployment ${removing?.version ?? ''}?`}
        confirmLabel="Delete deployment"
        destructive
        onConfirm={async () => {
          if (!removing) return;
          await deploymentApi.remove(organization.id, removing.id);
          await queryClient.invalidateQueries({ queryKey: ['deployments', organization.id, serviceId] });
        }}
        onClose={() => setRemoving(null)}
      >
        Removes it from the history and from root-cause analysis. A version detected from telemetry is recorded again
        within a few minutes if the service is still running it.
      </ConfirmDialog>
    </Panel>
  );
}
