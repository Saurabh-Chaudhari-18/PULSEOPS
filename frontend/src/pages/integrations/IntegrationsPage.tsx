import { Link as RouterLink } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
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
import { catalogApi } from '../../api/endpoints';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { PageHeader } from '../../components/PageHeader';
import { Panel } from '../../components/Panel';
import { Signal } from '../../components/Signal';
import { useOrg } from '../../layout/OrgContext';
import { connectionView, integrationLabel, isFresh, technologyLabel, timeAgo } from '../../lib/format';

export function IntegrationsPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    refetchInterval: 30_000,
  });
  const list = services.data?.content ?? [];
  return (
    <>
      <PageHeader
        title="Integrations"
        description="How each service sends data to PulseOps, and whether it is arriving. Open a service to change its method or follow its connection guide."
      />
      {services.isError && <ErrorNotice error={services.error} onRetry={() => void services.refetch()} />}
      <Paper variant="outlined" sx={{ mb: 3 }}>
        {services.isPending ? (
          <Box sx={{ px: 2 }}>
            <Loading label="Loading integrations" />
          </Box>
        ) : list.length === 0 ? (
          <EmptyState title="No services yet">
            Create a project and add a service under Applications to connect it.
          </EmptyState>
        ) : (
          <TableContainer>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Service</TableCell>
                  <TableCell>Technology</TableCell>
                  <TableCell>Method</TableCell>
                  <TableCell>Connection</TableCell>
                  <TableCell>Latest data</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {list.map((s) => {
                  const view = connectionView(s.connection?.status, isFresh(s.connection?.lastTelemetryAt));
                  return (
                    <TableRow key={s.id} hover>
                      <TableCell>
                        <Link
                          component={RouterLink}
                          to={`/o/${orgId}/services/${s.id}/connection`}
                          sx={{ fontWeight: 600 }}
                        >
                          {s.name}
                        </Link>
                        <Typography variant="caption" component="div">
                          {s.projectName}
                          {s.status === 'ARCHIVED' ? ', archived' : ''}
                        </Typography>
                      </TableCell>
                      <TableCell>{s.technology ? technologyLabel[s.technology] : ''}</TableCell>
                      <TableCell>
                        {s.connection?.integrationType ? integrationLabel[s.connection.integrationType] : 'Not chosen'}
                      </TableCell>
                      <TableCell>
                        <Signal health={view.health} label={view.label} />
                        {s.connection?.lastError && (
                          <Typography variant="caption" component="div">
                            {s.connection.lastError}
                          </Typography>
                        )}
                      </TableCell>
                      <TableCell>
                        {s.connection?.lastTelemetryAt ? timeAgo(s.connection.lastTelemetryAt) : 'none yet'}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Paper>
      <Panel title="Integration keys">
        <Typography variant="body2">
          Keys belong to a project and can be limited to one service. Create, rotate and revoke them on each project's
          page under{' '}
          <Link component={RouterLink} to={`/o/${orgId}/projects`}>
            Applications
          </Link>
          . Rotating issues a new key and keeps the old one working for 24 hours, so you can redeploy without losing
          data.
        </Typography>
      </Panel>
    </>
  );
}
