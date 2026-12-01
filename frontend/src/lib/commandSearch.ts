/** What the quick-search box can open: a screen, a service or an application. */
export interface CommandItem {
  id: string;
  kind: 'page' | 'service' | 'application';
  label: string;
  /** Shown beside the label and searched too, e.g. the application a service belongs to. */
  detail?: string;
  /** Extra words that should find this item ("sql" for Database monitoring). */
  keywords?: string[];
  to: string;
}

const KIND_ORDER: Record<CommandItem['kind'], number> = { page: 0, service: 1, application: 2 };

function normalise(text: string): string {
  return text.toLowerCase().normalize('NFKD').replace(/[̀-ͯ]/g, '');
}

/**
 * Score of one text for a query, higher is better, 0 for no match:
 * whole text 100, prefix 80, a word starts with it 60, contains it 40,
 * all letters in order (e.g. "dbm" for "Database monitoring") 10–20.
 */
export function matchScore(text: string, query: string): number {
  const t = normalise(text);
  const q = normalise(query).trim();
  if (!q) return 1;
  if (t === q) return 100;
  if (t.startsWith(q)) return 80;
  if (t.split(/[\s/_.-]+/).some((word) => word.startsWith(q))) return 60;
  if (t.includes(q)) return 40;
  let at = 0;
  let gaps = 0;
  for (const ch of q) {
    if (ch === ' ') continue;
    const found = t.indexOf(ch, at);
    if (found < 0) return 0;
    if (found > at) gaps++;
    at = found + 1;
  }
  return Math.max(10, 20 - gaps);
}

/** Every word of the query must match the label, detail or keywords; best matches first. */
export function searchCommands(items: CommandItem[], query: string, limit = 12): CommandItem[] {
  const words = normalise(query).trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return items.filter((i) => i.kind === 'page').slice(0, limit);
  const scored: { item: CommandItem; score: number }[] = [];
  for (const item of items) {
    let total = 0;
    let all = true;
    for (const word of words) {
      const best = Math.max(
        matchScore(item.label, word),
        item.detail ? matchScore(item.detail, word) * 0.6 : 0,
        ...(item.keywords ?? []).map((k) => matchScore(k, word) * 0.8),
      );
      if (best === 0) {
        all = false;
        break;
      }
      total += best;
    }
    if (all) scored.push({ item, score: total + (matchScore(item.label, query) === 100 ? 50 : 0) });
  }
  return scored
    .sort(
      (a, b) =>
        b.score - a.score ||
        KIND_ORDER[a.item.kind] - KIND_ORDER[b.item.kind] ||
        a.item.label.localeCompare(b.item.label),
    )
    .slice(0, limit)
    .map((s) => s.item);
}

/** The shortcut that opens search, ignoring "/" while someone is typing in a field. */
export function isSearchShortcut(event: {
  key: string;
  ctrlKey: boolean;
  metaKey: boolean;
  altKey: boolean;
  target: EventTarget | null;
}): boolean {
  if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase() === 'k') return true;
  if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey) return false;
  const target = event.target as { tagName?: string; isContentEditable?: boolean } | null;
  const tag = target?.tagName?.toUpperCase();
  return !(tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target?.isContentEditable);
}
