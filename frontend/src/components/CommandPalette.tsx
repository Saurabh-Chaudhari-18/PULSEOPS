import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Box, Dialog, InputBase, Typography } from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import DnsOutlined from '@mui/icons-material/DnsOutlined';
import AppsOutlined from '@mui/icons-material/AppsOutlined';
import PersonOutline from '@mui/icons-material/PersonOutline';
import { catalogApi, projectApi } from '../api/endpoints';
import { searchCommands, type CommandItem } from '../lib/commandSearch';
import { visibleNav } from '../layout/navigation';
import { P, useOrg } from '../layout/OrgContext';
import { fonts, tokens } from '../theme';

const KIND_LABEL: Record<CommandItem['kind'], string> = {
  page: 'Screen',
  service: 'Service',
  application: 'Application',
};

/**
 * Quick search (Ctrl+K or "/"): type part of a screen, service or application name and press
 * Enter. Built as a combobox so screen readers announce the highlighted result.
 */
export function CommandPalette({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { organization, can } = useOrg();
  const orgId = organization.id;
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const listId = useId();
  const listRef = useRef<HTMLUListElement>(null);

  const services = useQuery({
    queryKey: ['catalog-services', orgId],
    queryFn: () => catalogApi.services(orgId),
    enabled: open && can(P.telemetryRead),
    staleTime: 60_000,
  });
  const projects = useQuery({
    queryKey: ['projects', orgId, 'ACTIVE', ''],
    queryFn: () => projectApi.list(orgId, 'ACTIVE'),
    enabled: open && can(P.projectRead),
    staleTime: 60_000,
  });

  const nav = useMemo(() => visibleNav(orgId, can), [orgId, can]);
  const pageIcons = useMemo(
    () => new Map(nav.flatMap((g) => g.items).map((item) => [`page:${item.key}`, item.icon])),
    [nav],
  );

  const items = useMemo<CommandItem[]>(() => {
    const pages = nav.flatMap((group) =>
      group.items.map((item) => ({
        id: `page:${item.key}`,
        kind: 'page' as const,
        label: item.label,
        detail: group.label,
        keywords: item.keywords,
        to: item.to,
      })),
    );
    pages.push({
      id: 'page:account',
      kind: 'page',
      label: 'Account settings',
      detail: 'You',
      keywords: ['password', 'profile', 'sessions', 'sign out everywhere'],
      to: `/o/${orgId}/account`,
    });
    const serviceItems = (services.data?.content ?? [])
      .filter((s) => s.status === 'ACTIVE')
      .map((s) => ({
        id: `service:${s.id}`,
        kind: 'service' as const,
        label: s.name,
        detail: s.projectName,
        to: `/o/${orgId}/services/${s.id}`,
      }));
    const projectItems = (projects.data?.content ?? []).map((p) => ({
      id: `project:${p.id}`,
      kind: 'application' as const,
      label: p.name,
      to: `/o/${orgId}/projects/${p.id}`,
    }));
    return [...pages, ...serviceItems, ...projectItems];
  }, [orgId, nav, services.data, projects.data]);

  const results = useMemo(() => searchCommands(items, query), [items, query]);

  useEffect(() => {
    if (open) {
      setQuery('');
      setActive(0);
    }
  }, [open]);

  useEffect(() => setActive(0), [query]);

  useEffect(() => {
    listRef.current?.querySelector<HTMLElement>(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  const go = (item: CommandItem | undefined) => {
    if (!item) return;
    onClose();
    navigate(item.to);
  };

  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      setActive((i) => (results.length ? (i + 1) % results.length : 0));
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActive((i) => (results.length ? (i - 1 + results.length) % results.length : 0));
    } else if (event.key === 'Enter') {
      event.preventDefault();
      go(results[active]);
    }
  };

  const loading = services.isFetching || projects.isFetching;

  return (
    <Dialog
      open={open}
      onClose={onClose}
      fullWidth
      maxWidth="sm"
      aria-label="Quick search"
      sx={{ '& .MuiDialog-container': { alignItems: 'flex-start' } }}
      slotProps={{ paper: { sx: { mt: { xs: 2, sm: '12vh' } } } }}
    >
      <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.25, px: 2, borderBottom: 1, borderColor: 'divider' }}>
        <SearchIcon sx={{ color: tokens.muted }} aria-hidden />
        <InputBase
          autoFocus
          fullWidth
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={onKeyDown}
          placeholder="Go to a screen, service or application"
          inputProps={{
            role: 'combobox',
            'aria-label': 'Search screens, services and applications',
            'aria-expanded': true,
            'aria-controls': listId,
            'aria-activedescendant': results[active] ? `${listId}-${active}` : undefined,
            'aria-autocomplete': 'list',
          }}
          sx={{ py: 1.75, fontSize: 16 }}
        />
      </Box>
      <Box
        component="ul"
        id={listId}
        role="listbox"
        ref={listRef}
        aria-label="Results"
        sx={{ listStyle: 'none', m: 0, p: 0.75, maxHeight: '55vh', overflowY: 'auto' }}
      >
        {results.map((item, index) => {
          const Icon =
            item.kind === 'service'
              ? DnsOutlined
              : item.kind === 'application'
                ? AppsOutlined
                : (pageIcons.get(item.id) ?? PersonOutline);
          const selected = index === active;
          return (
            <Box
              component="li"
              key={item.id}
              id={`${listId}-${index}`}
              data-index={index}
              role="option"
              aria-selected={selected}
              onMouseMove={() => setActive(index)}
              onClick={() => go(item)}
              sx={{
                display: 'flex',
                alignItems: 'center',
                gap: 1.5,
                px: 1.25,
                py: 1,
                borderRadius: 1,
                cursor: 'pointer',
                bgcolor: selected ? tokens.cobaltSoft : 'transparent',
              }}
            >
              <Icon fontSize="small" sx={{ color: selected ? tokens.cobalt : tokens.muted }} aria-hidden />
              <Box sx={{ minWidth: 0, flex: 1 }}>
                <Typography
                  sx={{
                    color: tokens.ink,
                    fontWeight: 500,
                    overflow: 'hidden',
                    textOverflow: 'ellipsis',
                    whiteSpace: 'nowrap',
                    fontFamily: item.kind === 'service' ? fonts.mono : undefined,
                    fontSize: item.kind === 'service' ? 13 : 14,
                  }}
                >
                  {item.label}
                </Typography>
              </Box>
              <Typography variant="caption" sx={{ flexShrink: 0 }}>
                {item.kind === 'page'
                  ? item.detail
                  : item.detail
                    ? `${KIND_LABEL[item.kind]} in ${item.detail}`
                    : KIND_LABEL[item.kind]}
              </Typography>
            </Box>
          );
        })}
        {results.length === 0 && (
          <Box component="li" sx={{ px: 1.5, py: 3, textAlign: 'center' }}>
            <Typography variant="body2" color="text.secondary">
              {loading ? 'Loading services and applications…' : `Nothing matches "${query.trim()}".`}
            </Typography>
          </Box>
        )}
      </Box>
      <Box
        sx={{
          display: 'flex',
          gap: 2,
          px: 2,
          py: 1,
          borderTop: 1,
          borderColor: 'divider',
          bgcolor: tokens.paper,
          flexWrap: 'wrap',
        }}
        aria-hidden
      >
        <Typography variant="caption">↑ ↓ to move</Typography>
        <Typography variant="caption">Enter to open</Typography>
        <Typography variant="caption">Esc to close</Typography>
      </Box>
    </Dialog>
  );
}
