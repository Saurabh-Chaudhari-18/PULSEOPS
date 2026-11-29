import { useState, type FormEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import { errorMessage } from '../../api/client';
import { settingsApi } from '../../api/endpoints';
import type { RetentionType } from '../../api/types';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { P, useOrg } from '../../layout/OrgContext';
import { formatDate, formatDateTime } from '../../lib/format';
import { fmtCount } from '../../lib/numbers';
import { useFormError } from '../../lib/useFormError';
import { fonts } from '../../theme';

function OrganizationPanel() {
  const { organization, can } = useOrg();
  const queryClient = useQueryClient();
  const [name, setName] = useState(organization.name);
  const [description, setDescription] = useState(organization.description ?? '');
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);
  const form = useFormError();
  const canEdit = can(P.orgManage);
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setSaved(false);
    form.clear();
    try {
      await settingsApi.updateOrganization(organization.id, name.trim(), description.trim() || undefined);
      await queryClient.invalidateQueries({ queryKey: ['organizations'] });
      setSaved(true);
    } catch (e) {
      form.setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Panel
      title="Organization"
      description={`Identifier ${organization.slug}, created ${formatDate(organization.createdAt)}.`}
    >
      {form.general && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {form.general}
        </Alert>
      )}
      {saved && (
        <Alert severity="success" sx={{ mb: 2 }}>
          Saved.
        </Alert>
      )}
      <Box component="form" onSubmit={submit} noValidate sx={{ display: 'grid', gap: 2, maxWidth: 520 }}>
        <TextField
          label="Name"
          value={name}
          onChange={(e) => setName(e.target.value)}
          disabled={!canEdit}
          error={!!form.field('name')}
          helperText={form.field('name')}
        />
        <TextField
          label="Description"
          value={description}
          onChange={(e) => setDescription(e.target.value)}
          disabled={!canEdit}
          multiline
          minRows={2}
        />
        {canEdit && (
          <Box>
            <Button type="submit" variant="contained" disabled={busy || name.trim().length < 2}>
              Save organization
            </Button>
          </Box>
        )}
      </Box>
    </Panel>
  );
}

function RetentionRow({
  row,
  canEdit,
  onChange,
}: {
  row: RetentionType;
  canEdit: boolean;
  onChange: (rows: RetentionType[]) => void;
}) {
  const { organization } = useOrg();
  const [days, setDays] = useState(String(row.retentionDays));
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const changed = Number(days) !== row.retentionDays;
  const run = async (action: () => Promise<RetentionType[]>) => {
    setBusy(true);
    setError(null);
    try {
      onChange(await action());
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <TableRow>
      <TableCell>
        <Typography variant="body2" sx={{ fontWeight: 600 }}>
          {row.label}
        </Typography>
        {error !== null && (
          <Typography variant="caption" sx={{ color: 'error.main' }}>
            {errorMessage(error)}
          </Typography>
        )}
      </TableCell>
      <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
        {row.rows === null ? '—' : `${fmtCount(row.rows)}${row.rowsCapped ? '+' : ''}`}
      </TableCell>
      <TableCell>{row.oldest ? formatDate(row.oldest) : '—'}</TableCell>
      <TableCell sx={{ minWidth: 220 }}>
        {canEdit ? (
          <Box sx={{ display: 'flex', gap: 1, alignItems: 'center' }}>
            <TextField
              value={days}
              onChange={(e) => setDays(e.target.value.replace(/[^0-9]/g, ''))}
              sx={{ width: 90 }}
              slotProps={{ htmlInput: { inputMode: 'numeric', 'aria-label': `${row.label} retention in days` } }}
            />
            <Typography variant="body2">days</Typography>
            {changed && (
              <Button
                size="small"
                variant="contained"
                disabled={busy || !days}
                onClick={() => void run(() => settingsApi.setRetention(organization.id, row.dataType, Number(days)))}
              >
                Save
              </Button>
            )}
            {!changed && row.custom && (
              <Button
                size="small"
                disabled={busy}
                onClick={() => void run(() => settingsApi.resetRetention(organization.id, row.dataType))}
              >
                Use default ({row.defaultDays})
              </Button>
            )}
          </Box>
        ) : (
          `${row.retentionDays} days${row.custom ? '' : ' (default)'}`
        )}
      </TableCell>
    </TableRow>
  );
}

function RetentionPanel() {
  const { organization, can } = useOrg();
  const queryClient = useQueryClient();
  const retention = useQuery({
    queryKey: ['retention', organization.id],
    queryFn: () => settingsApi.retention(organization.id),
  });
  return (
    <Panel
      title="Data retention"
      description="Older data is deleted every hour. Incidents, their timelines and the anomalies linked to them are always kept."
      flush
    >
      {retention.isError && (
        <Box sx={{ p: 2 }}>
          <ErrorNotice error={retention.error} onRetry={() => void retention.refetch()} />
        </Box>
      )}
      {retention.isPending ? (
        <Box sx={{ px: 2 }}>
          <Loading label="Loading retention" />
        </Box>
      ) : (
        retention.data && (
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Data</TableCell>
                  <TableCell align="right">Stored</TableCell>
                  <TableCell>Oldest</TableCell>
                  <TableCell>Keep for</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {retention.data.map((r) => (
                  <RetentionRow
                    key={r.dataType + r.retentionDays}
                    row={r}
                    canEdit={can(P.orgManage)}
                    onChange={() => void queryClient.invalidateQueries({ queryKey: ['retention', organization.id] })}
                  />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )
      )}
    </Panel>
  );
}

function AuditPanel() {
  const { organization } = useOrg();
  const [page, setPage] = useState(0);
  const [action, setAction] = useState('');
  const audit = useQuery({
    queryKey: ['audit', organization.id, page, action.trim()],
    queryFn: () => settingsApi.audit(organization.id, page, action.trim() || undefined),
  });
  return (
    <Panel
      title="Audit log"
      description="Every change to the organization, its members, keys, incidents and alerts, newest first."
      flush
      actions={
        <TextField
          placeholder="Filter by action, e.g. incident."
          value={action}
          onChange={(e) => {
            setAction(e.target.value);
            setPage(0);
          }}
          sx={{ width: 240 }}
        />
      }
    >
      {audit.isError && (
        <Box sx={{ p: 2 }}>
          <ErrorNotice error={audit.error} onRetry={() => void audit.refetch()} />
        </Box>
      )}
      {audit.isPending ? (
        <Box sx={{ px: 2 }}>
          <Loading label="Loading audit log" />
        </Box>
      ) : (
        audit.data && (
          <>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>When</TableCell>
                    <TableCell>Who</TableCell>
                    <TableCell>Action</TableCell>
                    <TableCell>Details</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {audit.data.content.map((a) => (
                    <TableRow key={a.id}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(a.createdAt)}</TableCell>
                      <TableCell>{a.actorEmail ?? 'PulseOps'}</TableCell>
                      <TableCell sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>{a.action}</TableCell>
                      <TableCell sx={{ fontFamily: fonts.mono, fontSize: 12, maxWidth: 420, wordBreak: 'break-all' }}>
                        {a.detailsJson && a.detailsJson !== '{}' ? a.detailsJson : ''}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
            <Box sx={{ display: 'flex', gap: 1, alignItems: 'center', justifyContent: 'flex-end', p: 1.5 }}>
              <Typography variant="caption">
                Page {audit.data.totalPages === 0 ? 0 : page + 1} of {audit.data.totalPages} (
                {fmtCount(audit.data.totalElements)} entries)
              </Typography>
              <Button size="small" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                Previous
              </Button>
              <Button size="small" disabled={page + 1 >= audit.data.totalPages} onClick={() => setPage((p) => p + 1)}>
                Next
              </Button>
            </Box>
          </>
        )
      )}
    </Panel>
  );
}

export function SettingsPage() {
  const { can } = useOrg();
  return (
    <>
      <PageHeader title="Settings" description="Your organization, how long its data is kept, and who changed what." />
      <OrganizationPanel />
      <RetentionPanel />
      {can(P.auditRead) && <AuditPanel />}
    </>
  );
}
