import { Link as RouterLink } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Typography } from '@mui/material';
import { errorMessage } from '../../api/client';
import { incidentApi } from '../../api/endpoints';
import type { Hypothesis } from '../../api/types';
import { Loading } from '../../components/Feedback';
import { Panel } from '../../components/Panel';
import { formatDateTime, timeAgo } from '../../lib/format';
import { fonts, tokens } from '../../theme';

/** Confidence is a number and a word; the bar shows how far it is from the 0.9 ceiling. */
export function Confidence({ value, label }: { value: number; label: string }) {
  const colour = label === 'likely' ? tokens.cobalt : label === 'possible' ? tokens.inkSoft : tokens.muted;
  return (
    <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
      <Box sx={{ width: 72, height: 6, borderRadius: 3, bgcolor: tokens.cobaltSoft }} aria-hidden>
        <Box sx={{ width: `${Math.min(1, value / 0.9) * 100}%`, height: '100%', borderRadius: 3, bgcolor: colour }} />
      </Box>
      <Typography variant="body2" sx={{ fontWeight: 600, color: tokens.ink }}>
        {Math.round(value * 100)}% {label}
      </Typography>
    </Box>
  );
}

export function HypothesisCard({ h, orgId, rank }: { h: Hypothesis; orgId: string; rank: number }) {
  return (
    <Box sx={{ py: 2.25, '& + &': { borderTop: 1, borderColor: 'divider' } }}>
      <Box sx={{ display: 'flex', gap: 2, alignItems: 'baseline', flexWrap: 'wrap' }}>
        <Typography variant="h3" sx={{ flex: '1 1 300px' }}>
          {rank === 0 && h.code !== 'undetermined' ? 'Most likely: ' : ''}
          {h.title}
        </Typography>
        <Confidence value={h.confidence} label={h.confidenceLabel} />
      </Box>
      <Typography sx={{ mt: 0.5, maxWidth: '80ch' }}>{h.summary}</Typography>
      <Box sx={{ display: 'grid', gap: 2.5, gridTemplateColumns: { md: '1fr 1fr' }, mt: 1.5 }}>
        <Box>
          <Typography variant="h4" sx={{ mb: 0.5 }}>
            What points to it
          </Typography>
          <Box component="ul" sx={{ m: 0, pl: 2.5 }}>
            {h.observations.map((o) => (
              <Typography component="li" variant="body2" key={o} sx={{ mb: 0.25 }}>
                {o}
              </Typography>
            ))}
          </Box>
          {h.against.length > 0 && (
            <>
              <Typography variant="h4" sx={{ mt: 1.5, mb: 0.5 }}>
                What argues against it
              </Typography>
              <Box component="ul" sx={{ m: 0, pl: 2.5 }}>
                {h.against.map((o) => (
                  <Typography component="li" variant="body2" key={o}>
                    {o}
                  </Typography>
                ))}
              </Box>
            </>
          )}
          {(h.traceIds.length > 0 || h.operation || h.logMessage || h.dependency || h.version) && (
            <Box sx={{ mt: 1.5, display: 'grid', gap: 0.5 }}>
              {h.version && (
                <Typography variant="body2">
                  Version:{' '}
                  <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                    {h.version}
                  </Box>
                  {h.previousVersion && h.previousVersion !== h.version && (
                    <>
                      {' '}
                      (before:{' '}
                      <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                        {h.previousVersion}
                      </Box>
                      )
                    </>
                  )}
                  {h.commitSha && (
                    <>
                      , commit{' '}
                      <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                        {h.commitSha.slice(0, 12)}
                      </Box>
                    </>
                  )}
                </Typography>
              )}
              {h.operation && (
                <Typography variant="body2">
                  Statement:{' '}
                  <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                    {h.operation}
                  </Box>
                </Typography>
              )}
              {h.dependency && <Typography variant="body2">Outgoing call: {h.dependency}</Typography>}
              {h.logMessage && (
                <Typography variant="body2">
                  Log message:{' '}
                  <Box component="span" sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}>
                    {h.logMessage}
                  </Box>
                </Typography>
              )}
              {h.traceIds.length > 0 && (
                <Typography variant="body2">
                  Example traces:{' '}
                  {h.traceIds.map((t, i) => (
                    <span key={t}>
                      {i > 0 && ', '}
                      <Link
                        component={RouterLink}
                        to={`/o/${orgId}/traces/${t}`}
                        sx={{ fontFamily: fonts.mono, fontSize: 12.5 }}
                      >
                        {t.slice(0, 12)}…
                      </Link>
                    </span>
                  ))}
                </Typography>
              )}
            </Box>
          )}
        </Box>
        <Box>
          <Typography variant="h4" sx={{ mb: 0.5 }}>
            How to check it
          </Typography>
          <Box component="ol" sx={{ m: 0, pl: 2.5 }}>
            {h.steps.map((s) => (
              <Typography component="li" variant="body2" key={s} sx={{ mb: 0.5 }}>
                {s}
              </Typography>
            ))}
          </Box>
        </Box>
      </Box>
    </Box>
  );
}

export function RcaPanel({ orgId, incidentId, canRun }: { orgId: string; incidentId: string; canRun: boolean }) {
  const queryClient = useQueryClient();
  const analysis = useQuery({
    queryKey: ['analysis', orgId, incidentId],
    queryFn: () => incidentApi.analysis(orgId, incidentId),
  });
  const run = useMutation({
    mutationFn: () => incidentApi.analyze(orgId, incidentId),
    onSuccess: (data) => {
      queryClient.setQueryData(['analysis', orgId, incidentId], data);
      void queryClient.invalidateQueries({ queryKey: ['incident', orgId, incidentId] });
    },
  });
  const a = analysis.data;
  return (
    <Panel
      title="Root cause analysis"
      description={
        a?.analyzedAt
          ? `Analysed ${timeAgo(a.analyzedAt)}${a.period ? `, comparing ${formatDateTime(a.period.from)}–${formatDateTime(a.period.to)} with the period before` : ''}.`
          : 'Ranks possible causes by how much of the telemetry supports them.'
      }
      actions={
        canRun && (
          <Button size="small" variant="outlined" onClick={() => run.mutate()} disabled={run.isPending}>
            {run.isPending ? 'Analysing…' : a?.analyzedAt ? 'Analyse again' : 'Analyse now'}
          </Button>
        )
      }
    >
      {run.isError && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {errorMessage(run.error)}
        </Alert>
      )}
      {analysis.isPending ? (
        <Loading label="Loading analysis" />
      ) : analysis.isError ? (
        <Alert severity="error">{errorMessage(analysis.error)}</Alert>
      ) : !a?.analyzedAt ? (
        <Typography variant="body2" color="text.secondary">
          Not analysed yet. Automatic incidents are analysed within a minute of opening.
        </Typography>
      ) : (
        <>
          <Alert severity="info" variant="outlined" sx={{ mb: 1 }}>
            {a.note}
          </Alert>
          {a.hypotheses.map((h, i) => (
            <HypothesisCard key={h.code + (h.serviceName ?? '') + i} h={h} orgId={orgId} rank={i} />
          ))}
          {a.similarIncidents.length > 0 && (
            <Box sx={{ borderTop: 1, borderColor: 'divider', pt: 2 }}>
              <Typography variant="h3" sx={{ mb: 1 }}>
                Similar past incidents
              </Typography>
              {a.similarIncidents.map((s) => (
                <Box key={(s.incidentId ?? s.title) + s.similarity} sx={{ mb: 1.5 }}>
                  <Box sx={{ display: 'flex', gap: 1.5, alignItems: 'baseline', flexWrap: 'wrap' }}>
                    {s.incidentId ? (
                      <Link
                        component={RouterLink}
                        to={`/o/${orgId}/incidents/${s.incidentId}`}
                        sx={{ fontWeight: 600 }}
                      >
                        {s.title}
                      </Link>
                    ) : (
                      <Typography sx={{ fontWeight: 600 }}>{s.title}</Typography>
                    )}
                    <Typography variant="caption">
                      {Math.round(s.similarity * 100)}% similar
                      {s.resolvedAt ? `, resolved ${formatDateTime(s.resolvedAt)}` : ''}
                    </Typography>
                  </Box>
                  <Typography variant="body2">
                    {s.resolutionNotes
                      ? `How it was resolved: ${s.resolutionNotes}`
                      : 'No resolution notes were written.'}
                  </Typography>
                </Box>
              ))}
            </Box>
          )}
        </>
      )}
    </Panel>
  );
}
