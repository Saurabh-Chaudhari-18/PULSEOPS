import { MenuItem, TextField } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { catalogApi } from '../api/endpoints';

/** Service filter for organization-wide screens. "" means all services. */
export function ServiceSelect({
  orgId,
  value,
  onChange,
  allowAll = true,
  width = 220,
}: {
  orgId: string;
  value: string;
  onChange: (serviceId: string) => void;
  allowAll?: boolean;
  width?: number;
}) {
  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    staleTime: 60_000,
  });
  const list = (services.data?.content ?? []).filter((s) => s.status === 'ACTIVE');
  return (
    <TextField
      select
      value={list.some((s) => s.id === value) || value === '' ? value : ''}
      onChange={(e) => onChange(e.target.value)}
      sx={{ width }}
      slotProps={{ select: { displayEmpty: true } }}
      aria-label="Service"
    >
      {allowAll && <MenuItem value="">All services</MenuItem>}
      {!allowAll && list.length === 0 && (
        <MenuItem value="" disabled>
          No services yet
        </MenuItem>
      )}
      {list.map((s) => (
        <MenuItem key={s.id} value={s.id}>
          {s.name}
          {s.projectName ? ` (${s.projectName})` : ''}
        </MenuItem>
      ))}
    </TextField>
  );
}
