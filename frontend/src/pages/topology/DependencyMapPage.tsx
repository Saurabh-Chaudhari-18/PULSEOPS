import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import {
  Box,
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
import { monitoringApi, topologyApi } from '../../api/endpoints';
import type { DependencyEdge, DependencyNode, HealthStatus } from '../../api/types';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import {
  edgePath,
  edgeWidth,
  isFailing,
  layoutDependencies,
  NODE_HEIGHT,
  NODE_WIDTH,
  type PlacedNode,
} from '../../lib/dependencyLayout';
import { fmtMs, fmtPct, healthView } from '../../lib/numbers';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { fonts, tokens } from '../../theme';

const TYPE_LABEL: Record<DependencyNode['type'], string> = {
  SERVICE: 'Service',
  DATABASE: 'Database',
  EXTERNAL: 'Outside PulseOps',
  MESSAGING: 'Message queue',
};

const HEALTH_INK = { ok: tokens.ok, watch: tokens.watch, critical: tokens.critical, idle: tokens.muted } as const;

const num = { fontVariantNumeric: 'tabular-nums' } as const;

function fmtPerMinute(v: number): string {
  if (v >= 100) return `${Math.round(v)}/min`;
  if (v >= 1) return `${v.toFixed(1)}/min`;
  return `${(v * 60).toFixed(1)}/h`;
}

function shorten(text: string, max: number): string {
  return text.length > max ? `${text.slice(0, max - 1)}…` : text;
}

function describeEdge(edge: DependencyEdge, names: Map<string, string>): string {
  const errors = edge.errorRate === null ? '' : `, ${fmtPct(edge.errorRate)} failed`;
  return `${names.get(edge.source) ?? edge.source} → ${names.get(edge.target) ?? edge.target}: ${fmtPerMinute(
    edge.callsPerMinute,
  )}${errors}, p95 ${fmtMs(edge.p95Ms)}`;
}

function NodeBox({
  node,
  health,
  onOpen,
}: {
  node: PlacedNode;
  health: HealthStatus | undefined;
  onOpen?: () => void;
}) {
  const view = health ? healthView[health] : undefined;
  const subtitle =
    node.type === 'SERVICE'
      ? (node.detail ?? 'Service')
      : node.type === 'DATABASE' && node.detail && node.detail !== node.name
        ? `${TYPE_LABEL.DATABASE} · ${node.detail}`
        : TYPE_LABEL[node.type];
  const interactive = onOpen !== undefined;
  return (
    <g
      transform={`translate(${node.x}, ${node.y})`}
      role={interactive ? 'link' : undefined}
      tabIndex={interactive ? 0 : undefined}
      aria-label={interactive ? `Open ${node.name}` : undefined}
      onClick={onOpen}
      onKeyDown={(e) => {
        if (interactive && (e.key === 'Enter' || e.key === ' ')) {
          e.preventDefault();
          onOpen?.();
        }
      }}
      style={{ cursor: interactive ? 'pointer' : 'default', outline: 'none' }}
      className="dep-node"
    >
      <title>{`${node.name} (${TYPE_LABEL[node.type]})`}</title>
      <rect
        width={NODE_WIDTH}
        height={NODE_HEIGHT}
        rx={6}
        fill={node.type === 'SERVICE' ? tokens.surface : tokens.paper}
        stroke={node.type === 'SERVICE' ? tokens.ruleStrong : tokens.rule}
        strokeDasharray={node.type === 'EXTERNAL' ? '4 3' : undefined}
      />
      <text x={12} y={22} fontSize={13} fontWeight={600} fill={tokens.ink} fontFamily={fonts.sans}>
        {shorten(node.name, 24)}
      </text>
      {view ? (
        <>
          <circle cx={16} cy={39} r={4} fill={HEALTH_INK[view.health]} />
          <text x={26} y={42.5} fontSize={11} fill={tokens.inkSoft} fontFamily={fonts.sans}>
            {shorten(`${view.label} · ${subtitle}`, 28)}
          </text>
        </>
      ) : (
        <text x={12} y={42} fontSize={11} fill={tokens.muted} fontFamily={fonts.sans}>
          {shorten(subtitle, 30)}
        </text>
      )}
    </g>
  );
}

export function DependencyMapPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const { preset, setPreset, range, refetchInterval } = useTimeRange();
  const [serviceId, setServiceId] = useUrlState('service');
  const [view, setView] = useUrlState('view');
  const [selected, setSelected] = useState<number | null>(null);

  const map = useQuery({
    queryKey: ['dependencies', orgId, preset.key, serviceId],
    queryFn: () => topologyApi.map(orgId, range(), undefined, serviceId || undefined),
    refetchInterval,
    placeholderData: keepPreviousData,
  });
  const health = useQuery({
    queryKey: ['map-health', orgId, preset.key],
    queryFn: () => monitoringApi.overview(orgId, range()),
    refetchInterval,
    placeholderData: keepPreviousData,
  });

  const data = map.data;
  const layout = useMemo(() => layoutDependencies(data ?? { nodes: [], edges: [] }), [data]);
  const names = useMemo(() => new Map((data?.nodes ?? []).map((n) => [n.id, n.name])), [data]);
  const healthById = useMemo(
    () => new Map((health.data?.allServices ?? []).map((s) => [`service:${s.serviceId}`, s.health.status])),
    [health.data],
  );
  const busiest = Math.max(0, ...(data?.edges ?? []).map((e) => e.callsPerMinute));
  const asTable = view === 'table';
  const edges = data?.edges ?? [];

  return (
    <>
      <PageHeader
        title="Dependency map"
        description="What each service calls — other services, databases, queues and systems outside PulseOps — measured from traces on the calling side."
      />
      <Box sx={{ display: 'flex', gap: 1.5, mb: 2.5, flexWrap: 'wrap', alignItems: 'center' }}>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
        <ServiceSelect orgId={orgId} value={serviceId} onChange={(id) => setServiceId(id)} />
        {edges.length > 0 && (
          <Link component="button" variant="body2" onClick={() => setView(asTable ? '' : 'table')}>
            {asTable ? 'Show map' : 'Show table'}
          </Link>
        )}
      </Box>

      {map.isError && <ErrorNotice error={map.error} onRetry={() => void map.refetch()} />}
      {map.isPending ? (
        <Loading label="Loading the dependency map" />
      ) : edges.length === 0 ? (
        <EmptyState title="No calls recorded in this period">
          The map is built from traces. Services instrumented with OpenTelemetry (for example the Java agent) report
          their calls to other services, databases and external APIs automatically. Choose a longer period, or check
          that traces arrive on the Traces page.
        </EmptyState>
      ) : asTable ? (
        <Paper variant="outlined">
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>From</TableCell>
                  <TableCell>To</TableCell>
                  <TableCell>Kind</TableCell>
                  <TableCell align="right">Calls</TableCell>
                  <TableCell align="right">Rate</TableCell>
                  <TableCell align="right">Failed</TableCell>
                  <TableCell align="right">p95</TableCell>
                  <TableCell align="right">Average</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {edges.map((e) => {
                  const target = layout.byId.get(e.target);
                  return (
                    <TableRow key={`${e.source}>${e.target}`}>
                      <TableCell>{names.get(e.source) ?? e.source}</TableCell>
                      <TableCell sx={{ fontFamily: target?.type === 'SERVICE' ? undefined : fonts.mono, fontSize: 13 }}>
                        {names.get(e.target) ?? e.target}
                      </TableCell>
                      <TableCell>{target ? TYPE_LABEL[target.type] : ''}</TableCell>
                      <TableCell align="right" sx={num}>
                        {e.calls.toLocaleString()}
                      </TableCell>
                      <TableCell align="right" sx={num}>
                        {fmtPerMinute(e.callsPerMinute)}
                      </TableCell>
                      <TableCell align="right" sx={{ ...num, color: isFailing(e) ? tokens.critical : undefined }}>
                        {e.errorRate === null ? '—' : fmtPct(e.errorRate)}
                        {isFailing(e) ? ' (failing)' : ''}
                      </TableCell>
                      <TableCell align="right" sx={num}>
                        {fmtMs(e.p95Ms)}
                      </TableCell>
                      <TableCell align="right" sx={num}>
                        {fmtMs(e.avgMs)}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </TableContainer>
        </Paper>
      ) : (
        <Paper variant="outlined" sx={{ p: 1, overflowX: 'auto' }}>
          <Box
            sx={{
              '& svg': { display: 'block' },
              '& .dep-node:focus-visible rect': { stroke: tokens.cobalt, strokeWidth: 2 },
              '& .dep-node:hover rect': { stroke: tokens.cobalt },
            }}
          >
            <svg
              width={layout.width}
              height={layout.height + 16}
              viewBox={`0 0 ${layout.width} ${layout.height + 16}`}
              role="img"
              aria-label={`Dependency map with ${layout.nodes.length} systems and ${edges.length} connections. A table view is available.`}
            >
              <defs>
                <marker
                  id="dep-arrow"
                  viewBox="0 0 10 10"
                  refX="9"
                  refY="5"
                  markerWidth="7"
                  markerHeight="7"
                  orient="auto"
                >
                  <path d="M 0 0 L 10 5 L 0 10 z" fill={tokens.muted} />
                </marker>
                <marker
                  id="dep-arrow-fail"
                  viewBox="0 0 10 10"
                  refX="9"
                  refY="5"
                  markerWidth="7"
                  markerHeight="7"
                  orient="auto"
                >
                  <path d="M 0 0 L 10 5 L 0 10 z" fill={tokens.critical} />
                </marker>
              </defs>
              {edges.map((e, i) => {
                const from = layout.byId.get(e.source);
                const to = layout.byId.get(e.target);
                if (!from || !to) return null;
                const failing = isFailing(e);
                const active = selected === i;
                return (
                  <g key={`${e.source}>${e.target}`}>
                    <path
                      d={edgePath(from, to)}
                      fill="none"
                      stroke={failing ? tokens.critical : active ? tokens.cobalt : tokens.ruleStrong}
                      strokeWidth={edgeWidth(e, busiest)}
                      strokeDasharray={failing ? '6 4' : undefined}
                      markerEnd={failing ? 'url(#dep-arrow-fail)' : 'url(#dep-arrow)'}
                    />
                    {/* A wide invisible stroke makes thin lines easy to point at. */}
                    <path
                      d={edgePath(from, to)}
                      fill="none"
                      stroke="transparent"
                      strokeWidth={14}
                      onMouseEnter={() => setSelected(i)}
                      onClick={() => setSelected(i)}
                      style={{ cursor: 'pointer' }}
                    >
                      <title>{describeEdge(e, names)}</title>
                    </path>
                  </g>
                );
              })}
              {layout.nodes.map((n) => (
                <NodeBox
                  key={n.id}
                  node={n}
                  health={healthById.get(n.id)}
                  onOpen={n.serviceId ? () => navigate(`/o/${orgId}/services/${n.serviceId}`) : undefined}
                />
              ))}
            </svg>
          </Box>
          <Box sx={{ px: 1, pb: 0.5, pt: 1, minHeight: 24 }}>
            {selected !== null && edges[selected] ? (
              <Typography variant="body2" sx={num}>
                {describeEdge(edges[selected], names)}
                {isFailing(edges[selected]) ? ' — failing' : ''}
              </Typography>
            ) : (
              <Typography variant="caption" color="text.secondary">
                Point at a connection for its numbers. Thicker lines carry more calls; red dashed lines mean 5% or more
                of the calls failed. Select a service to open it.
              </Typography>
            )}
          </Box>
        </Paper>
      )}
    </>
  );
}
