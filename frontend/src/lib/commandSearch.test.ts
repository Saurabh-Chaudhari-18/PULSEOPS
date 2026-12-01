import { describe, expect, it } from 'vitest';
import { isSearchShortcut, matchScore, searchCommands, type CommandItem } from './commandSearch';

const items: CommandItem[] = [
  { id: 'p1', kind: 'page', label: 'Overview', to: '/o/1/overview' },
  {
    id: 'p2',
    kind: 'page',
    label: 'Database monitoring',
    keywords: ['sql', 'queries'],
    to: '/o/1/database-monitoring',
  },
  { id: 'p3', kind: 'page', label: 'Incidents', to: '/o/1/incidents' },
  { id: 's1', kind: 'service', label: 'order-service', detail: 'Shop', to: '/o/1/services/s1' },
  { id: 's2', kind: 'service', label: 'payment-gateway', detail: 'Shop', to: '/o/1/services/s2' },
  { id: 'a1', kind: 'application', label: 'Shop', to: '/o/1/projects/a1' },
];

describe('matchScore', () => {
  it('ranks exact, prefix, word start, contains and letters in order', () => {
    expect(matchScore('Logs', 'logs')).toBe(100);
    expect(matchScore('Logs', 'lo')).toBe(80);
    expect(matchScore('Database monitoring', 'mon')).toBe(60);
    expect(matchScore('Database monitoring', 'abase')).toBe(40);
    expect(matchScore('Database monitoring', 'dbm')).toBeGreaterThanOrEqual(10);
    expect(matchScore('Logs', 'xyz')).toBe(0);
  });

  it('ignores case and accents', () => {
    expect(matchScore('Café service', 'CAFE')).toBe(80);
  });
});

describe('searchCommands', () => {
  it('shows the screens when nothing is typed', () => {
    expect(searchCommands(items, '').map((i) => i.id)).toEqual(['p1', 'p2', 'p3']);
  });

  it('finds services by name and puts the best match first', () => {
    expect(searchCommands(items, 'order')[0].id).toBe('s1');
    expect(searchCommands(items, 'pay').map((i) => i.id)).toEqual(['s2']);
  });

  it('uses keywords and details, and needs every word to match', () => {
    expect(searchCommands(items, 'sql')[0].id).toBe('p2');
    expect(searchCommands(items, 'shop pay').map((i) => i.id)).toEqual(['s2']);
    expect(searchCommands(items, 'shop')[0].id).toBe('a1');
    expect(searchCommands(items, 'nothing here')).toEqual([]);
  });
});

describe('isSearchShortcut', () => {
  const base = { ctrlKey: false, metaKey: false, altKey: false, target: null };
  it('opens on Ctrl+K, Cmd+K and "/" outside text fields', () => {
    expect(isSearchShortcut({ ...base, key: 'k', ctrlKey: true })).toBe(true);
    expect(isSearchShortcut({ ...base, key: 'K', metaKey: true })).toBe(true);
    expect(isSearchShortcut({ ...base, key: '/' })).toBe(true);
  });

  it('leaves "/" alone while typing', () => {
    expect(isSearchShortcut({ ...base, key: '/', target: { tagName: 'INPUT' } as unknown as EventTarget })).toBe(false);
    expect(isSearchShortcut({ ...base, key: '/', target: { tagName: 'textarea' } as unknown as EventTarget })).toBe(
      false,
    );
    expect(isSearchShortcut({ ...base, key: 'k' })).toBe(false);
  });
});
