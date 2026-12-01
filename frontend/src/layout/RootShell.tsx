import { useEffect, useRef, useState } from 'react';
import {
  Link as RouterLink,
  Outlet,
  ScrollRestoration,
  useLocation,
  useMatches,
  useRouteError,
} from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, CircularProgress, Typography } from '@mui/material';
import { orgApi } from '../api/endpoints';
import { useAuth } from '../auth/AuthContext';
import { documentTitle, isStaleBundleError } from '../lib/appErrors';
import { visuallyHidden } from '../theme';

/** Route `handle` used for the browser tab title and the screen-reader announcement. */
export interface RouteHandle {
  title?: string;
}

function usePageTitle(): string {
  const matches = useMatches();
  const { status } = useAuth();
  const orgId = matches.map((m) => m.params.orgId).find(Boolean);
  // Shares the cache entry the organization layout already loads: no extra request.
  const organizations = useQuery({
    queryKey: ['organizations'],
    queryFn: orgApi.list,
    enabled: !!orgId && status === 'signedIn',
  });
  const page = [...matches]
    .reverse()
    .map((m) => (m.handle as RouteHandle | undefined)?.title)
    .find(Boolean);
  const organization = organizations.data?.find((o) => o.id === orgId)?.name;
  return documentTitle(page, organization);
}

/** The part of a path that changes when someone goes to another screen (not another tab of it). */
function screenKey(pathname: string): string {
  return pathname.split('/').slice(0, 5).join('/');
}

/**
 * Wraps every route: keeps the tab title current, scrolls to the top on a new screen, and, for
 * keyboard and screen-reader users, moves focus to the content and announces the new screen.
 */
export function RootShell() {
  const title = usePageTitle();
  const { pathname } = useLocation();
  const [announcement, setAnnouncement] = useState('');
  const previous = useRef<string | null>(null);

  useEffect(() => {
    document.title = title;
  }, [title]);

  useEffect(() => {
    const key = screenKey(pathname);
    if (previous.current !== null && previous.current !== key) {
      const main = document.getElementById('main-content');
      main?.focus({ preventScroll: true });
      setAnnouncement(document.title);
    }
    previous.current = key;
  }, [pathname]);

  return (
    <>
      <ScrollRestoration getKey={(location) => screenKey(location.pathname)} />
      <Box role="status" aria-live="polite" sx={visuallyHidden}>
        {announcement}
      </Box>
      <Outlet />
    </>
  );
}

/**
 * Shown instead of a screen that failed to load or crashed, so one broken screen never blanks
 * the app. Error details stay in the browser console; the page shows no internals.
 */
export function RouteError() {
  const error = useRouteError();
  const stale = isStaleBundleError(error);

  useEffect(() => {
    document.title = documentTitle(stale ? 'Update available' : 'Something went wrong');
    if (!stale) console.error(error);
  }, [error, stale]);

  return (
    <Box sx={{ py: 6, px: 3, maxWidth: 560 }} role="alert">
      <Typography variant="h1">{stale ? 'PulseOps has been updated' : 'This screen hit a problem'}</Typography>
      <Typography sx={{ mt: 1, mb: 3 }}>
        {stale
          ? 'A newer version was installed while this tab was open. Reload to continue with it.'
          : 'Reloading usually fixes it. If it keeps happening, tell your PulseOps administrator what you were doing.'}
      </Typography>
      <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap' }}>
        <Button variant="contained" onClick={() => window.location.reload()}>
          Reload
        </Button>
        <Button variant="outlined" component={RouterLink} to="/" reloadDocument>
          Go to my organizations
        </Button>
      </Box>
    </Box>
  );
}

/** First paint while the opening screen downloads. */
export function StartingUp() {
  return (
    <Box sx={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <CircularProgress size={28} aria-label="Starting PulseOps" />
    </Box>
  );
}
