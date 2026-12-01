import { useEffect, useMemo, useState } from 'react';
import { Link as RouterLink, NavLink, Outlet, useNavigate, useNavigation, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Alert,
  Avatar,
  Box,
  Button,
  Divider,
  Drawer,
  IconButton,
  LinearProgress,
  ListItemIcon,
  ListItemText,
  Menu,
  MenuItem,
  Typography,
  useMediaQuery,
} from '@mui/material';
import MenuIcon from '@mui/icons-material/Menu';
import UnfoldMoreIcon from '@mui/icons-material/UnfoldMore';
import CheckIcon from '@mui/icons-material/Check';
import AddIcon from '@mui/icons-material/Add';
import SearchIcon from '@mui/icons-material/Search';
import { anomalyApi, incidentApi, orgApi } from '../api/endpoints';
import { useAuth } from '../auth/AuthContext';
import { CommandPalette } from '../components/CommandPalette';
import { ErrorNotice, Loading } from '../components/Feedback';
import { PulseMark } from '../components/PulseMark';
import { rememberOrganization } from '../lib/storage';
import { roleLabel } from '../lib/format';
import { badgeCount } from '../lib/appErrors';
import { isSearchShortcut } from '../lib/commandSearch';
import { tokens, visuallyHidden } from '../theme';
import { visibleNav } from './navigation';
import { OrgContext, P } from './OrgContext';
import { isApiError } from '../api/client';

const SIDEBAR = 236;

/** Counts shown beside a sidebar item: the number, and words for screen readers. */
type NavBadges = Partial<Record<string, { text: string; label: string; tone: 'critical' | 'neutral' }>>;

/** Active incidents and anomalies, refreshed every minute, for the sidebar. */
function useNavBadges(orgId: string, enabled: boolean): NavBadges {
  const lastFiveMinutes = () => {
    const to = new Date();
    return { from: new Date(to.getTime() - 5 * 60_000).toISOString(), to: to.toISOString() };
  };
  const incidents = useQuery({
    queryKey: ['nav-badges', 'incidents', orgId],
    queryFn: () => incidentApi.list(orgId, lastFiveMinutes(), { status: 'active' }),
    enabled,
    refetchInterval: 60_000,
  });
  const anomalies = useQuery({
    queryKey: ['nav-badges', 'anomalies', orgId],
    queryFn: () => anomalyApi.list(orgId, lastFiveMinutes(), { status: 'open' }),
    enabled,
    refetchInterval: 60_000,
  });
  const badges: NavBadges = {};
  const incidentText = incidents.data
    ? badgeCount(incidents.data.incidents.length, incidents.data.nextCursor !== null)
    : null;
  if (incidentText) {
    badges.incidents = {
      text: incidentText,
      label: `${incidentText} active ${incidentText === '1' ? 'incident' : 'incidents'}`,
      tone: 'critical',
    };
  }
  const anomalyText = anomalies.data
    ? badgeCount(anomalies.data.anomalies.length, anomalies.data.nextCursor !== null)
    : null;
  if (anomalyText) {
    badges.anomalies = {
      text: anomalyText,
      label: `${anomalyText} open ${anomalyText === '1' ? 'anomaly' : 'anomalies'}`,
      tone: 'neutral',
    };
  }
  return badges;
}

function Sidebar({
  orgId,
  can,
  badges,
  onNavigate,
}: {
  orgId: string;
  can: (p: string) => boolean;
  badges: NavBadges;
  onNavigate?: () => void;
}) {
  return (
    <Box
      component="nav"
      aria-label="Main"
      sx={{
        width: SIDEBAR,
        height: '100%',
        bgcolor: tokens.ink,
        color: tokens.sidebarText,
        display: 'flex',
        flexDirection: 'column',
      }}
    >
      <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.25, px: 2.25, height: 60 }}>
        <PulseMark />
        <Typography sx={{ color: '#FFFFFF', fontWeight: 600, fontSize: 16, letterSpacing: '-0.01em' }}>
          PulseOps
        </Typography>
      </Box>
      <Box
        sx={{
          flex: 1,
          overflowY: 'auto',
          px: 1.25,
          pt: 0.5,
          pb: 1.5,
          // Only needed on short windows: a thin dark scrollbar that belongs to the sidebar.
          scrollbarWidth: 'thin',
          scrollbarColor: `${tokens.sidebarActive} transparent`,
          '&::-webkit-scrollbar': { width: 8 },
          '&::-webkit-scrollbar-track': { background: 'transparent' },
          '&::-webkit-scrollbar-thumb': {
            backgroundColor: tokens.sidebarActive,
            borderRadius: 4,
            border: `2px solid ${tokens.ink}`,
          },
          '&::-webkit-scrollbar-thumb:hover': { backgroundColor: '#33415A' },
        }}
      >
        {visibleNav(orgId, can).map((group) => (
          <Box key={group.label} sx={{ mb: 1.5 }}>
            <Typography sx={{ px: 1.25, pb: 0.5, fontSize: 12, color: '#8592A8', fontWeight: 500 }}>
              {group.label}
            </Typography>
            {group.items.map((item) => {
              const Icon = item.icon;
              const badge = badges[item.key];
              return (
                <Box
                  key={item.to}
                  component={NavLink}
                  to={item.to}
                  onClick={onNavigate}
                  sx={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 1.25,
                    px: 1.25,
                    py: 0.65,
                    borderRadius: 1,
                    color: tokens.sidebarText,
                    textDecoration: 'none',
                    fontSize: 14,
                    '& .nav-icon': { color: '#8592A8' },
                    '&:hover': { bgcolor: '#1F2A40', color: '#FFFFFF', '& .nav-icon': { color: '#FFFFFF' } },
                    '&.active': {
                      bgcolor: tokens.sidebarActive,
                      color: '#FFFFFF',
                      boxShadow: `inset 3px 0 0 ${tokens.pulse}`,
                      '& .nav-icon': { color: tokens.pulse },
                    },
                  }}
                >
                  <Icon className="nav-icon" sx={{ fontSize: 18 }} aria-hidden />
                  <Box component="span" sx={{ flex: 1, minWidth: 0 }}>
                    {item.label}
                  </Box>
                  {badge && (
                    <>
                      <Box
                        component="span"
                        aria-hidden
                        sx={{
                          minWidth: 20,
                          px: 0.75,
                          py: '1px',
                          borderRadius: 10,
                          fontSize: 12,
                          fontWeight: 600,
                          textAlign: 'center',
                          lineHeight: '18px',
                          bgcolor: badge.tone === 'critical' ? tokens.critical : '#33415A',
                          color: '#FFFFFF',
                        }}
                      >
                        {badge.text}
                      </Box>
                      <Box component="span" sx={visuallyHidden}>
                        , {badge.label}
                      </Box>
                    </>
                  )}
                </Box>
              );
            })}
          </Box>
        ))}
      </Box>
    </Box>
  );
}

/** True while the browser reports no network connection. */
function useOffline(): boolean {
  const [offline, setOffline] = useState(() => typeof navigator !== 'undefined' && navigator.onLine === false);
  useEffect(() => {
    const update = () => setOffline(navigator.onLine === false);
    window.addEventListener('online', update);
    window.addEventListener('offline', update);
    return () => {
      window.removeEventListener('online', update);
      window.removeEventListener('offline', update);
    };
  }, []);
  return offline;
}

export function AppLayout() {
  const { orgId = '' } = useParams();
  const navigate = useNavigate();
  const { user, signOut } = useAuth();
  const wide = useMediaQuery('(min-width: 960px)');
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [orgMenu, setOrgMenu] = useState<HTMLElement | null>(null);
  const [userMenu, setUserMenu] = useState<HTMLElement | null>(null);
  const [searchOpen, setSearchOpen] = useState(false);
  const navigation = useNavigation();
  const offline = useOffline();

  const organizations = useQuery({ queryKey: ['organizations'], queryFn: orgApi.list });
  const access = useQuery({ queryKey: ['access', orgId], queryFn: () => orgApi.access(orgId), enabled: !!orgId });

  useEffect(() => {
    if (access.data) rememberOrganization(orgId);
  }, [access.data, orgId]);

  const organization = organizations.data?.find((o) => o.id === orgId);
  const context = useMemo(() => {
    if (!organization || !access.data) return null;
    const permissions = new Set(access.data.permissions);
    return {
      organization,
      organizations: organizations.data ?? [],
      access: access.data,
      can: (p: string) => permissions.has(p),
    };
  }, [organization, organizations.data, access.data]);

  const badges = useNavBadges(orgId, !!access.data?.permissions.includes(P.incidentRead));

  useEffect(() => {
    if (!context) return undefined;
    const onKey = (event: KeyboardEvent) => {
      if (!event.defaultPrevented && isSearchShortcut(event)) {
        event.preventDefault();
        setSearchOpen(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [context]);

  if (organizations.isPending || access.isPending) {
    return (
      <Box sx={{ p: 4 }}>
        <Loading label="Opening organization" />
      </Box>
    );
  }
  if (access.error && isApiError(access.error) && access.error.status === 404) {
    return (
      <Box sx={{ p: 4, maxWidth: 520 }}>
        <Typography variant="h2" gutterBottom>
          Organization not found
        </Typography>
        <Typography sx={{ mb: 2 }}>It does not exist or you are not a member of it.</Typography>
        <Button variant="contained" component={RouterLink} to="/">
          Go to my organizations
        </Button>
      </Box>
    );
  }
  if (organizations.error || access.error || !context) {
    return (
      <Box sx={{ p: 4 }}>
        <ErrorNotice
          error={organizations.error ?? access.error}
          onRetry={() => {
            void organizations.refetch();
            void access.refetch();
          }}
        />
      </Box>
    );
  }

  const sidebar = <Sidebar orgId={orgId} can={context.can} badges={badges} onNavigate={() => setDrawerOpen(false)} />;
  const initials = (user?.fullName || user?.email || '?')
    .split(/\s+/)
    .map((part) => part[0])
    .join('')
    .slice(0, 2)
    .toUpperCase();

  return (
    <OrgContext.Provider value={context}>
      <Box
        component="a"
        href="#main-content"
        sx={{
          ...visuallyHidden,
          '&:focus': {
            clip: 'auto',
            width: 'auto',
            height: 'auto',
            margin: 0,
            zIndex: 2000,
            top: 8,
            left: 8,
            px: 2,
            py: 1,
            bgcolor: tokens.surface,
            color: tokens.cobalt,
            border: `2px solid ${tokens.cobalt}`,
            borderRadius: 1,
            fontWeight: 600,
          },
        }}
      >
        Skip to main content
      </Box>
      <Box sx={{ display: 'flex', minHeight: '100vh' }}>
        {wide ? (
          <Box sx={{ width: SIDEBAR, flexShrink: 0, position: 'sticky', top: 0, height: '100vh' }}>{sidebar}</Box>
        ) : (
          <Drawer open={drawerOpen} onClose={() => setDrawerOpen(false)}>
            {sidebar}
          </Drawer>
        )}
        <Box sx={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}>
          <Box
            component="header"
            sx={{
              height: 60,
              display: 'flex',
              alignItems: 'center',
              gap: 1,
              px: { xs: 1.5, md: 3 },
              borderBottom: 1,
              borderColor: 'divider',
              bgcolor: 'background.paper',
              position: 'sticky',
              top: 0,
              zIndex: 10,
            }}
          >
            {!wide && (
              <IconButton aria-label="Open navigation" onClick={() => setDrawerOpen(true)}>
                <MenuIcon />
              </IconButton>
            )}
            <Button
              onClick={(e) => setOrgMenu(e.currentTarget)}
              endIcon={<UnfoldMoreIcon fontSize="small" />}
              aria-label="Switch organization"
              sx={{ color: tokens.ink, fontWeight: 600, maxWidth: 360, justifyContent: 'flex-start' }}
            >
              <Box component="span" sx={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                {context.organization.name}
              </Box>
            </Button>
            <Typography variant="caption" sx={{ display: { xs: 'none', sm: 'block' } }}>
              {roleLabel[context.access.role] ?? context.access.role}
            </Typography>
            <Box sx={{ flex: 1 }} />
            <Button
              onClick={() => setSearchOpen(true)}
              startIcon={<SearchIcon fontSize="small" />}
              aria-keyshortcuts="Control+K /"
              sx={{
                color: tokens.muted,
                fontWeight: 400,
                border: 1,
                borderColor: 'divider',
                minWidth: { xs: 0, sm: 220 },
                justifyContent: 'flex-start',
                '& .MuiButton-startIcon': { mr: { xs: 0, sm: 1 } },
              }}
            >
              <Box component="span" sx={{ display: { xs: 'none', sm: 'inline' }, flex: 1, textAlign: 'left' }}>
                Search
              </Box>
              <Box
                component="kbd"
                sx={{
                  display: { xs: 'none', sm: 'inline' },
                  fontSize: 11,
                  px: 0.75,
                  border: 1,
                  borderColor: 'divider',
                  borderRadius: 0.75,
                  color: tokens.muted,
                }}
              >
                Ctrl K
              </Box>
              <Box component="span" sx={visuallyHidden}>
                {' '}
                screens, services and applications
              </Box>
            </Button>
            <IconButton onClick={(e) => setUserMenu(e.currentTarget)} aria-label="Account menu">
              <Avatar
                sx={{
                  width: 32,
                  height: 32,
                  fontSize: 13,
                  bgcolor: tokens.cobaltSoft,
                  color: tokens.cobalt,
                  fontWeight: 600,
                }}
              >
                {initials}
              </Avatar>
            </IconButton>
            {navigation.state === 'loading' && (
              <LinearProgress
                aria-label="Opening screen"
                sx={{ position: 'absolute', left: 0, right: 0, bottom: -1, height: 2 }}
              />
            )}
          </Box>
          {offline && (
            <Alert severity="warning" variant="outlined" sx={{ borderRadius: 0, borderInline: 0, borderTop: 0 }}>
              You are offline. PulseOps will refresh its data when the connection returns.
            </Alert>
          )}
          <CommandPalette open={searchOpen} onClose={() => setSearchOpen(false)} />

          <Menu anchorEl={orgMenu} open={!!orgMenu} onClose={() => setOrgMenu(null)}>
            {context.organizations.map((o) => (
              <MenuItem
                key={o.id}
                selected={o.id === orgId}
                onClick={() => {
                  setOrgMenu(null);
                  navigate(`/o/${o.id}`);
                }}
              >
                <ListItemIcon>{o.id === orgId && <CheckIcon fontSize="small" />}</ListItemIcon>
                <ListItemText primary={o.name} secondary={roleLabel[o.myRole] ?? o.myRole} />
              </MenuItem>
            ))}
            <Divider />
            <MenuItem
              onClick={() => {
                setOrgMenu(null);
                navigate('/organizations/new');
              }}
            >
              <ListItemIcon>
                <AddIcon fontSize="small" />
              </ListItemIcon>
              New organization
            </MenuItem>
          </Menu>

          <Menu anchorEl={userMenu} open={!!userMenu} onClose={() => setUserMenu(null)}>
            <Box sx={{ px: 2, py: 1, maxWidth: 280 }}>
              <Typography variant="h4">{user?.fullName}</Typography>
              <Typography variant="caption">{user?.email}</Typography>
            </Box>
            <Divider />
            <MenuItem
              onClick={() => {
                setUserMenu(null);
                navigate(`/o/${orgId}/account`);
              }}
            >
              Account settings
            </MenuItem>
            <MenuItem
              onClick={async () => {
                setUserMenu(null);
                await signOut();
                navigate('/login', { replace: true });
              }}
            >
              Sign out
            </MenuItem>
          </Menu>

          <Box
            component="main"
            id="main-content"
            tabIndex={-1}
            sx={{
              flex: 1,
              px: { xs: 2, md: 4 },
              py: { xs: 2.5, md: 4 },
              maxWidth: 1240,
              width: '100%',
              '&:focus': { outline: 'none' },
            }}
          >
            <Outlet />
          </Box>
        </Box>
      </Box>
    </OrgContext.Provider>
  );
}
