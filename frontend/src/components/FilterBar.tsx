import type { ReactNode } from 'react';
import { Box, Button } from '@mui/material';

/** One left-aligned row of filters above the content they scope. */
export function FilterBar({ children }: { children: ReactNode }) {
  return <Box sx={{ display: 'flex', gap: 1.5, mb: 2.5, flexWrap: 'wrap', alignItems: 'center' }}>{children}</Box>;
}

export function LoadMore({ show, loading, onClick }: { show: boolean; loading: boolean; onClick: () => void }) {
  if (!show) return null;
  return (
    <Box sx={{ display: 'flex', justifyContent: 'center', py: 2 }}>
      <Button variant="outlined" onClick={onClick} disabled={loading}>
        {loading ? 'Loading…' : 'Load more'}
      </Button>
    </Box>
  );
}
