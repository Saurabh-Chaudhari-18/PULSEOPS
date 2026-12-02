import type { ErrorIssue, IssueStatus } from '../api/types';
import type { Health } from './format';

export const issueStatusText: Record<IssueStatus, string> = {
  unresolved: 'Unresolved',
  resolved: 'Resolved',
  ignored: 'Ignored',
};

/** What is notable about an issue in the period: new, regressed, or neither. */
export function issueBadge(issue: Pick<ErrorIssue, 'isNew' | 'status' | 'regressedAt'>, from: string): string | null {
  if (issue.isNew) return 'New';
  if (issue.status === 'unresolved' && issue.regressedAt && issue.regressedAt >= from) return 'Regressed';
  return null;
}

export function issueHealth(issue: Pick<ErrorIssue, 'status' | 'regressedAt'>): Health {
  if (issue.status === 'resolved') return 'ok';
  if (issue.status === 'ignored') return 'idle';
  return issue.regressedAt ? 'critical' : 'watch';
}

/** "2.5.0" or "2.5.0 → 2.5.1" when the issue spans versions; null without versions. */
export function versionSpan(first: string | null, last: string | null): string | null {
  if (!first && !last) return null;
  if (!first || !last || first === last) return first ?? last;
  return `${first} → ${last}`;
}

/** Heights 0–1 for a sparkline; all zeros stays flat. */
export function sparkline(values: number[]): number[] {
  const max = Math.max(0, ...values);
  return values.map((v) => (max === 0 ? 0 : v / max));
}

/** The first meaningful lines of a stack trace, for a compact preview. */
export function stackPreview(stack: string | null | undefined, lines = 8): string {
  if (!stack) return '';
  const all = stack.split('\n').filter((l) => l.trim() !== '');
  if (all.length <= lines) return all.join('\n');
  const rest = all.length - lines;
  return `${all.slice(0, lines).join('\n')}\n… ${rest} more line${rest === 1 ? '' : 's'}`;
}
