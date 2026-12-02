import { useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Box,
  Button,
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
import { sloApi } from '../../api/endpoints';
import type { Slo, SloStatus } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { Signal } from '../../components/Signal';
import { StatRow, StatTile } from '../../components/StatTile';
import { P, useOrg } from '../../layout/OrgContext';
import { fmtBudget, fmtBurn, fmtSli, fmtTarget, sloScope, sloStatusView } from '../../lib/slo';
import { useUrlState } from '../../lib/useUrlState';
import { tokens } from '../../theme';
import { SloDialog } from './SloDialogs';

/** A thin bar for the share of error budget left; overspent shows empty, in red, with the word. */
export function BudgetBar({ remaining, status }: { remaining: number | null; status: SloStatus }) {
  const width = remaining === null ? 0 : Math.max(0, Math.min(1, remaining)) * 100;
  const colour = { healthy: tokens.ok, at_risk: tokens.watch, breached: tokens.critical, no_data: tokens.muted }[
    status
  ];
  return (
    <Box sx={{ minWidth: 120 }}>
      <Typography variant="body2" sx={{ fontVariantNumeric: 'tabular-nums', mb: 0.5 }}>
        {fmtBudget(remaining)}
      </Typography>
      <Box sx={{ height: 6, borderRadius: 3, bgcolor: tokens.paper, border: `1px solid ${tokens.rule}` }} aria-hidden>
        <Box sx={{ height: '100%', width: `${width}%`, borderRadius: 3, bgcolor: colour }} />
      </Box>
    </Box>
  );
}

const ORDER: Record<SloStatus, number> = { breached: 0, at_risk: 1, healthy: 2, no_data: 3 };

export function SlosPage() {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const [serviceId, setServiceId] = useUrlState('service');
  const [creating, setCreating] = useState(false);
  const list = useQuery({
    queryKey: ['slos', orgId, serviceId],
    queryFn: () => sloApi.list(orgId, serviceId || undefined),
    refetchInterval: 60_000,
  });
  const slos = [...(list.data?.slos ?? [])].sort(
    (a, b) => ORDER[a.health.status] - ORDER[b.health.status] || a.name.localeCompare(b.name),
  );
  const count = (s: SloStatus) => slos.filter((x) => x.health.status === s).length;
  const canManage = can(P.projectManage);

  return (
    <>
      <PageHeader
        title="Service levels"
        description="Objectives for how reliable each service must be, and how much error budget is left to spend before users notice."
        actions={
          canManage && (
            <Button variant="contained" onClick={() => setCreating(true)}>
              New SLO
            </Button>
          )
        }
      />
      {list.error && <ErrorNotice error={list.error} onRetry={() => list.refetch()} />}
      {list.isLoading && <Loading />}
      {list.data && list.data.slos.length === 0 && !serviceId && (
        <Paper variant="outlined">
          <EmptyState
            title="No service level objectives yet"
            action={
              canManage && (
                <Button variant="contained" onClick={() => setCreating(true)}>
                  Create your first SLO
                </Button>
              )
            }
          >
            An SLO is a promise such as "99.9% of checkout requests succeed over 30 days". The 0.1% that may fail is the
            error budget: PulseOps shows how much of it is left and how fast it is being spent, and can alert before it
            runs out.
          </EmptyState>
        </Paper>
      )}
      {slos.length > 0 && (
        <StatRow>
          <StatTile label="Objectives" value={slos.length} />
          <StatTile label="Budget spent" value={count('breached')} detail="Objective missed in its window" />
          <StatTile label="At risk" value={count('at_risk')} detail="Under 25% left, or burning fast" />
          <StatTile label="Healthy" value={count('healthy')} />
        </StatRow>
      )}
      {list.data && (list.data.slos.length > 0 || serviceId) && (
        <Paper variant="outlined">
          <Box sx={{ px: 2, py: 1.5, borderBottom: 1, borderColor: 'divider' }}>
            <ServiceSelect orgId={orgId} value={serviceId} onChange={setServiceId} />
          </Box>
          {slos.length === 0 ? (
            <EmptyState title="No SLOs for this service" />
          ) : (
            <TableContainer>
              <Table>
                <TableHead>
                  <TableRow>
                    <TableCell>Objective</TableCell>
                    <TableCell>Status</TableCell>
                    <TableCell align="right">Now</TableCell>
                    <TableCell>Error budget left</TableCell>
                    <TableCell align="right">Burn rate (1 h)</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {slos.map((s) => (
                    <SloRow key={s.id} slo={s} orgId={orgId} onOpen={() => navigate(`/o/${orgId}/slos/${s.id}`)} />
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
        </Paper>
      )}
      {creating && (
        <SloDialog
          orgId={orgId}
          slo={null}
          thresholds={list.data?.latencyThresholds}
          windows={list.data?.windows}
          open
          onClose={() => setCreating(false)}
          onSaved={(id) => {
            setCreating(false);
            navigate(`/o/${orgId}/slos/${id}`);
          }}
        />
      )}
    </>
  );
}

function SloRow({ slo, orgId, onOpen }: { slo: Slo; orgId: string; onOpen: () => void }) {
  const h = slo.health;
  const view = sloStatusView[h.status];
  return (
    <TableRow hover sx={{ cursor: 'pointer' }} onClick={onOpen}>
      <TableCell sx={{ minWidth: 260 }}>
        <Link
          component={RouterLink}
          to={`/o/${orgId}/slos/${slo.id}`}
          onClick={(e) => e.stopPropagation()}
          fontWeight={600}
        >
          {slo.name}
        </Link>
        <Typography variant="body2" color="text.secondary">
          {slo.objectiveText} over {slo.windowDays} days
        </Typography>
        <Typography variant="caption" color="text.secondary">
          {slo.serviceName}, {slo.routeTemplate ? sloScope(slo.httpMethod, slo.routeTemplate) : 'all endpoints'}
        </Typography>
      </TableCell>
      <TableCell>
        <Signal health={view.health} label={view.label} />
      </TableCell>
      <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
        {fmtSli(h.sli)}
        <Typography variant="caption" component="div" color="text.secondary">
          target {fmtTarget(slo.targetPercent)}
        </Typography>
      </TableCell>
      <TableCell>
        <BudgetBar remaining={h.budgetRemaining} status={h.status} />
      </TableCell>
      <TableCell align="right" sx={{ fontVariantNumeric: 'tabular-nums' }}>
        {fmtBurn(h.burnRate1h)}
      </TableCell>
    </TableRow>
  );
}
