import { useEffect, type ReactNode } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Box, Paper, Typography } from '@mui/material';
import { catalogApi, monitoringApi } from '../../api/endpoints';
import { EmptyState, ErrorNotice, Loading } from '../../components/Feedback';
import { FilterBar } from '../../components/FilterBar';
import { PageHeader } from '../../components/PageHeader';
import { ServiceSelect } from '../../components/ServiceSelect';
import { TimeRangePicker } from '../../components/TimeRangePicker';
import { useOrg } from '../../layout/OrgContext';
import { useTimeRange } from '../../lib/timeRange';
import { useUrlState } from '../../lib/useUrlState';
import { ServiceRows } from '../overview/OverviewPage';
import { ServiceDatabaseTab } from '../services/ServiceDatabaseTab';
import { ServicePerformanceTab } from '../services/ServicePerformanceTab';

/** Every service with its health for the period. */
export function ServicesPage() {
  const { organization } = useOrg();
  const orgId = organization.id;
  const { preset, setPreset, range, refetchInterval } = useTimeRange();
  const overview = useQuery({
    queryKey: ['overview', orgId, preset.key, ''],
    queryFn: () => monitoringApi.overview(orgId, range()),
    refetchInterval,
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader
        title="Services"
        description="Every running application you monitor, with its health in the chosen period."
      />
      <FilterBar>
        <TimeRangePicker value={preset.key} onChange={setPreset} />
      </FilterBar>
      {overview.isError && <ErrorNotice error={overview.error} onRetry={() => void overview.refetch()} />}
      <Paper variant="outlined">
        {!overview.data ? (
          overview.isPending && (
            <Box sx={{ px: 2 }}>
              <Loading label="Loading services" />
            </Box>
          )
        ) : overview.data.allServices.length === 0 ? (
          <EmptyState title="No services yet">
            Add services to a project under Applications, then connect them.
          </EmptyState>
        ) : (
          <ServiceRows orgId={orgId} services={overview.data.allServices} range={preset.key} />
        )}
      </Paper>
    </>
  );
}

/** Picks the service from the address bar, or the first one, for the per-service monitoring screens. */
function useChosenService(orgId: string): [string, (id: string) => void, boolean] {
  const [serviceId, setServiceId] = useUrlState('service');
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    staleTime: 60_000,
  });
  const first = (services.data?.content ?? []).find((s) => s.status === 'ACTIVE')?.id ?? '';
  useEffect(() => {
    if (!serviceId && first) setServiceId(first);
  }, [serviceId, first, setServiceId]);
  return [serviceId || first, setServiceId, services.isPending];
}

function PerServiceScreen({
  title,
  description,
  children,
}: {
  title: string;
  description: string;
  children: (serviceId: string) => ReactNode;
}) {
  const { organization } = useOrg();
  const orgId = organization.id;
  const [serviceId, setServiceId, loading] = useChosenService(orgId);
  return (
    <>
      <PageHeader title={title} description={description} />
      <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5, mb: 2 }}>
        <Typography variant="body2" color="text.secondary">
          Service
        </Typography>
        <ServiceSelect orgId={orgId} value={serviceId} onChange={setServiceId} allowAll={false} width={280} />
      </Box>
      {loading ? (
        <Loading label="Loading services" />
      ) : !serviceId ? (
        <Paper variant="outlined">
          <EmptyState title="No services yet">Add and connect a service first.</EmptyState>
        </Paper>
      ) : (
        children(serviceId)
      )}
    </>
  );
}

export function ApiMonitoringPage() {
  return (
    <PerServiceScreen
      title="API monitoring"
      description="Latency, throughput and errors of one service and each of its endpoints."
    >
      {(id) => <ServicePerformanceTab key={id} serviceId={id} />}
    </PerServiceScreen>
  );
}

export function DatabaseMonitoringPage() {
  return (
    <PerServiceScreen
      title="Database monitoring"
      description="How much time one service spends in its database, and which statements cost it."
    >
      {(id) => <ServiceDatabaseTab key={id} serviceId={id} />}
    </PerServiceScreen>
  );
}
