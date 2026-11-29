import { Link as RouterLink } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Box, Link, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography } from '@mui/material';
import { analyticsApi } from '../../api/endpoints';
import { ChartGrid, TimeSeriesChart, toRows } from '../../components/charts/TimeSeriesChart';
import { SERIES } from '../../components/charts/chartTheme';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar } from '../../components/FilterBar';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { StatRow, StatTile } from '../../components/StatTile';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { metricLabel } from '../../lib/metrics';
import { fmtCount, fmtDuration, fmtMs, fmtPct, fmtRate } from '../../lib/numbers';
import { useTimeRange } from '../../lib/timeRange';
import { fonts, tokens } from '../../theme';

const num = { fontVariantNumeric: 'tabular-nums' } as const;

export function AnalyticsPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range } = useTimeRange();
  const traffic = useQuery({
    queryKey: ['an-traffic', orgId, preset.key],
    queryFn: () => analyticsApi.traffic(orgId, range()),
    placeholderData: keepPreviousData,
  });
  const incidents = useQuery({
    queryKey: ['an-incidents', orgId, preset.key],
    queryFn: () => analyticsApi.incidents(orgId, range()),
    placeholderData: keepPreviousData,
  });
  const reliability = useQuery({
    queryKey: ['an-reliability', orgId, preset.key],
    queryFn: () => analyticsApi.reliability(orgId, range()),
    placeholderData: keepPreviousData,
  });
  const slowest = useQuery({
    queryKey: ['an-endpoints', orgId, preset.key],
    queryFn: () => analyticsApi.endpoints(orgId, range(), 'p95'),
    placeholderData: keepPreviousData,
  });

  const points = traffic.data?.points ?? [];
  const i = incidents.data;

  return (
    <>
      <PageHeader
        title="Analytics"
        description="Trends across the whole organization: traffic, reliability and how incidents are handled."
      />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
      </FilterBar>

      {incidents.isError && <ErrorNotice error={incidents.error} onRetry={() => void incidents.refetch()} />}
      {i ? (
        <StatRow>
          <StatTile
            label="Incidents opened"
            value={fmtCount(i.opened)}
            detail={`${i.automatic} automatic, ${i.opened - i.automatic} reported`}
          />
          <StatTile
            label="Active now"
            value={fmtCount(i.activeNow)}
            detail={`${i.bySeverity.critical} critical, ${i.bySeverity.high} high opened in the period`}
          />
          <StatTile
            label="Time to acknowledge"
            value={fmtDuration(i.timeToAcknowledge.medianSeconds)}
            detail={
              i.timeToAcknowledge.count > 0
                ? `Median of ${i.timeToAcknowledge.count}; average ${fmtDuration(i.timeToAcknowledge.averageSeconds)}`
                : 'None acknowledged yet'
            }
          />
          <StatTile
            label="Time to resolve"
            value={fmtDuration(i.timeToResolve.medianSeconds)}
            detail={
              i.timeToResolve.count > 0
                ? `Median of ${i.timeToResolve.count}; average ${fmtDuration(i.timeToResolve.averageSeconds)}`
                : 'None resolved yet'
            }
          />
        </StatRow>
      ) : (
        incidents.isPending && <Loading label="Loading analytics" />
      )}

      {traffic.isError && <ErrorNotice error={traffic.error} onRetry={() => void traffic.refetch()} />}
      <ChartGrid min={300}>
        <TimeSeriesChart
          title="Requests"
          rows={toRows(points, { rps: (p) => p.requestsPerSecond })}
          series={[{ key: 'rps', label: 'Requests', color: SERIES[0] }]}
          format={fmtRate}
        />
        <TimeSeriesChart
          title="Server error rate"
          rows={toRows(points, { err: (p) => (p.requests > 0 ? p.errorRate : null) })}
          series={[{ key: 'err', label: 'Error rate', color: SERIES[0] }]}
          format={fmtPct}
        />
        <TimeSeriesChart
          title="p95 latency"
          rows={toRows(points, { p95: (p) => p.p95Ms })}
          series={[{ key: 'p95', label: 'p95', color: SERIES[0] }]}
          format={fmtMs}
        />
        {i && (
          <TimeSeriesChart
            title="Incidents"
            rows={toRows(i.series, { opened: (p) => p.opened, resolved: (p) => p.resolved })}
            series={[
              { key: 'opened', label: 'Opened', color: SERIES[1] },
              { key: 'resolved', label: 'Resolved', color: SERIES[0] },
            ]}
            format={(v) => fmtCount(v)}
            emptyText="No incidents in this period."
          />
        )}
      </ChartGrid>

      {i && (
        <Box sx={{ display: 'grid', gap: 3, gridTemplateColumns: { md: '1fr 1fr' }, mb: 0 }}>
          <Panel title="Most common causes" description="The leading root-cause hypothesis of each incident.">
            {i.causes.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No analysed incidents in this period.
              </Typography>
            ) : (
              i.causes.map((c) => (
                <Box key={c.code} sx={{ display: 'flex', justifyContent: 'space-between', py: 0.5 }}>
                  <Typography variant="body2" sx={{ color: tokens.ink }}>
                    {c.title}
                  </Typography>
                  <Typography variant="body2" sx={num}>
                    {c.incidents}
                  </Typography>
                </Box>
              ))
            )}
          </Panel>
          <Panel title="Services most involved" description="Incidents per service, counting linked anomalies.">
            {i.services.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No incidents in this period.
              </Typography>
            ) : (
              i.services.map((s) => (
                <Box key={s.serviceId} sx={{ display: 'flex', justifyContent: 'space-between', py: 0.5 }}>
                  <Link component={RouterLink} to={`/o/${orgId}/services/${s.serviceId}`} variant="body2">
                    {s.serviceName}
                  </Link>
                  <Typography variant="body2" sx={num}>
                    {s.incidents}
                  </Typography>
                </Box>
              ))
            )}
          </Panel>
          <Panel title="Anomalies by measure">
            {i.anomalies.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No anomalies in this period.
              </Typography>
            ) : (
              i.anomalies.map((a) => (
                <Box key={a.metric} sx={{ display: 'flex', justifyContent: 'space-between', py: 0.5 }}>
                  <Typography variant="body2" sx={{ color: tokens.ink }}>
                    {metricLabel[a.metric] ?? a.metric}
                  </Typography>
                  <Typography variant="body2" sx={num}>
                    {a.total} ({a.serious} high or critical)
                  </Typography>
                </Box>
              ))
            )}
          </Panel>
          <Panel title="Alert rules that fired most">
            {i.alerts.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No alerts fired in this period.
              </Typography>
            ) : (
              i.alerts.map((a) => (
                <Box key={a.ruleId} sx={{ display: 'flex', justifyContent: 'space-between', py: 0.5, gap: 2 }}>
                  <Typography variant="body2" sx={{ color: tokens.ink }}>
                    {a.ruleName}
                  </Typography>
                  <Typography variant="body2" sx={num}>
                    {a.fired} times, {fmtDuration(a.averageDurationSeconds)} on average
                  </Typography>
                </Box>
              ))
            )}
          </Panel>
        </Box>
      )}

      <Panel
        title="Reliability by service"
        description="Least available first. Availability is the share of requests not answered with 5xx."
        flush
      >
        {reliability.isError && (
          <Box sx={{ p: 2 }}>
            <ErrorNotice error={reliability.error} onRetry={() => void reliability.refetch()} />
          </Box>
        )}
        {reliability.data && (
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Service</TableCell>
                  <TableCell align="right">Availability</TableCell>
                  <TableCell align="right">Requests</TableCell>
                  <TableCell align="right">p95</TableCell>
                  <TableCell align="right">Incidents</TableCell>
                  <TableCell align="right">Anomalies</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {reliability.data.services.map((s) => (
                  <TableRow key={s.serviceId}>
                    <TableCell>
                      <Link component={RouterLink} to={`/o/${orgId}/services/${s.serviceId}`}>
                        {s.serviceName}
                      </Link>
                      <Typography variant="caption" component="div">
                        {s.projectName}
                      </Typography>
                    </TableCell>
                    <TableCell
                      align="right"
                      sx={{
                        ...num,
                        fontWeight: 600,
                        color: s.availability !== null && s.availability < 0.99 ? tokens.critical : undefined,
                      }}
                    >
                      {s.availability === null
                        ? 'No traffic'
                        : `${(s.availability * 100).toFixed(s.availability >= 0.999 ? 2 : 1)}%`}
                    </TableCell>
                    <TableCell align="right" sx={num}>
                      {fmtCount(s.requests)}
                    </TableCell>
                    <TableCell align="right" sx={num}>
                      {fmtMs(s.p95Ms)}
                    </TableCell>
                    <TableCell align="right" sx={num}>
                      {s.incidents}
                    </TableCell>
                    <TableCell align="right" sx={num}>
                      {s.anomalies}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Panel>

      <Panel title="Slowest endpoints" description="Across all services, by p95 latency." flush>
        {slowest.data && slowest.data.endpoints.length === 0 ? (
          <Typography variant="body2" color="text.secondary" sx={{ p: 2.5 }}>
            No requests in this period.
          </Typography>
        ) : (
          slowest.data && (
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>Endpoint</TableCell>
                    <TableCell>Service</TableCell>
                    <TableCell align="right">Requests</TableCell>
                    <TableCell align="right">Errors</TableCell>
                    <TableCell align="right">p95</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {slowest.data.endpoints.map((e) => (
                    <TableRow key={`${e.serviceId} ${e.endpoint.method} ${e.endpoint.route}`}>
                      <TableCell sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                        <Box component="span" sx={{ fontWeight: 600, mr: 1 }}>
                          {e.endpoint.method}
                        </Box>
                        {e.endpoint.route}
                      </TableCell>
                      <TableCell>
                        <Link component={RouterLink} to={`/o/${orgId}/services/${e.serviceId}`}>
                          {e.serviceName}
                        </Link>
                      </TableCell>
                      <TableCell align="right" sx={num}>
                        {fmtCount(e.endpoint.requests)}
                      </TableCell>
                      <TableCell align="right" sx={num}>
                        {fmtPct(e.endpoint.errorRate)}
                      </TableCell>
                      <TableCell align="right" sx={{ ...num, fontWeight: 600 }}>
                        {fmtMs(e.endpoint.p95Ms)}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )
        )}
      </Panel>
    </>
  );
}
