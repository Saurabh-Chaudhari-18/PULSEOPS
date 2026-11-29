import { useMemo, useState } from 'react';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Link, Paper, Typography } from '@mui/material';
import { exploreApi } from '../../api/endpoints';
import type { SpanView } from '../../api/types';
import { ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { Signal } from '../../components/Signal';
import { useOrg } from '../../layout/OrgContext';
import { formatDateTime } from '../../lib/format';
import { fmtMs } from '../../lib/numbers';
import { fonts, tokens } from '../../theme';
import { SERIES } from '../../components/charts/chartTheme';
import { LogRow } from '../logs/LogsPage';

/** Spans of one service share a colour; the colours follow the order services appear in the trace. */
const SERVICE_COLOURS = [SERIES[0], SERIES[1], SERIES[2], '#6250d6', '#008300', '#e87ba4'];

function SpanDetail({ span }: { span: SpanView }) {
  const attributes = span.attributes ? Object.entries(span.attributes) : [];
  return (
    <Box sx={{ p: 2, borderTop: 1, borderColor: 'divider', bgcolor: tokens.paper }}>
      <Typography variant="h4">{span.name}</Typography>
      <Typography variant="body2" sx={{ mt: 0.5 }}>
        {span.serviceName}, {span.kind.toLowerCase()} span, {fmtMs(span.durationMs)} starting at +{fmtMs(span.offsetMs)}
        {span.orphan && ' — its parent span was not received'}
      </Typography>
      {span.status === 'ERROR' && (
        <Alert severity="error" variant="outlined" sx={{ mt: 1 }}>
          {span.statusMessage || 'The span reported an error.'}
        </Alert>
      )}
      {attributes.length > 0 && (
        <Box
          component="dl"
          sx={{
            m: 0,
            mt: 1.5,
            display: 'grid',
            gridTemplateColumns: 'minmax(140px, max-content) 1fr',
            columnGap: 2,
            rowGap: 0.5,
          }}
        >
          {attributes.map(([k, v]) => (
            <Box key={k} sx={{ display: 'contents' }}>
              <Typography component="dt" variant="caption" sx={{ fontFamily: fonts.mono }}>
                {k}
              </Typography>
              <Typography
                component="dd"
                variant="body2"
                sx={{ m: 0, fontFamily: fonts.mono, fontSize: 12.5, wordBreak: 'break-all' }}
              >
                {typeof v === 'string' ? v : JSON.stringify(v)}
              </Typography>
            </Box>
          ))}
        </Box>
      )}
    </Box>
  );
}

export function TraceDetailPage() {
  const { traceId = '' } = useParams();
  const { organization } = useOrg();
  const orgId = organization.id;
  const [selected, setSelected] = useState<string | null>(null);
  const trace = useQuery({ queryKey: ['trace', orgId, traceId], queryFn: () => exploreApi.trace(orgId, traceId) });

  const colours = useMemo(() => {
    const map = new Map<string, string>();
    trace.data?.spans.forEach((s) => {
      if (!map.has(s.serviceName)) map.set(s.serviceName, SERVICE_COLOURS[map.size % SERVICE_COLOURS.length]);
    });
    return map;
  }, [trace.data]);

  if (trace.isPending) return <Loading label="Loading trace" />;
  if (trace.isError) return <ErrorNotice error={trace.error} onRetry={() => void trace.refetch()} />;
  const t = trace.data;
  const total = Math.max(t.durationMs, 0.001);
  const root = t.spans[0];

  return (
    <>
      <PageHeader
        above={
          <Link component={RouterLink} to={`/o/${orgId}/traces`} variant="body2">
            Distributed traces
          </Link>
        }
        title={root ? root.name : 'Trace'}
        description={
          <>
            {formatDateTime(t.startTime)}, {fmtMs(t.durationMs)}, {t.spanCount} spans across {t.services.join(', ')}.{' '}
            <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
              {t.traceId}
            </Box>
          </>
        }
      />
      {!t.complete && (
        <Alert severity="info" variant="outlined" sx={{ mb: 2 }}>
          The root span of this trace has not been received, so the trace starts at its earliest known span.
        </Alert>
      )}
      {t.truncated && (
        <Alert severity="info" variant="outlined" sx={{ mb: 2 }}>
          Only the first 2,000 spans are shown.
        </Alert>
      )}

      <Paper variant="outlined" sx={{ mb: 3, overflow: 'hidden' }}>
        <Box
          sx={{
            display: 'flex',
            gap: 2,
            px: 2,
            py: 1.25,
            borderBottom: 1,
            borderColor: 'divider',
            flexWrap: 'wrap',
            alignItems: 'center',
          }}
        >
          <Typography variant="h3" sx={{ flex: 1 }}>
            Timeline
          </Typography>
          {[...colours.entries()].map(([service, colour]) => (
            <Box key={service} sx={{ display: 'flex', alignItems: 'center', gap: 0.75 }}>
              <Box sx={{ width: 12, height: 8, borderRadius: 0.5, bgcolor: colour }} />
              <Typography variant="caption">{service}</Typography>
            </Box>
          ))}
        </Box>
        <Box role="list" aria-label="Spans">
          {t.spans.map((s) => {
            const left = (s.offsetMs / total) * 100;
            const width = Math.max((s.durationMs / total) * 100, 0.4);
            const open = selected === s.spanId;
            return (
              <Box key={s.spanId} role="listitem">
                <Box
                  component="button"
                  onClick={() => setSelected(open ? null : s.spanId)}
                  aria-expanded={open}
                  sx={{
                    all: 'unset',
                    boxSizing: 'border-box',
                    width: '100%',
                    display: 'grid',
                    gridTemplateColumns: { xs: '1fr', md: 'minmax(220px, 34%) 1fr 80px' },
                    gap: 1.5,
                    alignItems: 'center',
                    px: 2,
                    py: 0.6,
                    cursor: 'pointer',
                    bgcolor: open ? tokens.cobaltSoft : 'transparent',
                    '&:hover': { bgcolor: open ? tokens.cobaltSoft : tokens.paper },
                    '&:focus-visible': { outline: `2px solid ${tokens.cobalt}`, outlineOffset: -2 },
                  }}
                >
                  <Box
                    sx={{
                      pl: `${Math.min(s.depth, 12) * 14}px`,
                      minWidth: 0,
                      display: 'flex',
                      alignItems: 'center',
                      gap: 1,
                    }}
                  >
                    {s.status === 'ERROR' && <Signal health="critical" label="Error:" />}
                    <Typography variant="body2" noWrap sx={{ color: tokens.ink }} title={s.name}>
                      {s.name}
                    </Typography>
                  </Box>
                  <Box sx={{ position: 'relative', height: 10, bgcolor: tokens.paper, borderRadius: 0.5 }}>
                    <Box
                      sx={{
                        position: 'absolute',
                        left: `${left}%`,
                        width: `${width}%`,
                        top: 0,
                        bottom: 0,
                        borderRadius: 0.5,
                        bgcolor: colours.get(s.serviceName),
                        outline: s.status === 'ERROR' ? `2px solid ${tokens.critical}` : 'none',
                      }}
                    />
                  </Box>
                  <Typography variant="body2" sx={{ textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}>
                    {fmtMs(s.durationMs)}
                  </Typography>
                </Box>
                {open && <SpanDetail span={s} />}
              </Box>
            );
          })}
        </Box>
      </Paper>

      <Panel title="Logs written during this trace" flush>
        {t.logs.length === 0 ? (
          <Typography variant="body2" color="text.secondary" sx={{ p: 2.5 }}>
            No log lines carry this trace ID.
          </Typography>
        ) : (
          t.logs.map((l) => <LogRow key={l.id} entry={l} orgId={orgId} />)
        )}
      </Panel>
    </>
  );
}
