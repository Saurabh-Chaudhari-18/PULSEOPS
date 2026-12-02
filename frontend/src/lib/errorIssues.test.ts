import { describe, expect, it } from 'vitest';
import { issueBadge, issueHealth, sparkline, stackPreview, versionSpan } from './errorIssues';

describe('error issues', () => {
  it('marks new and regressed issues', () => {
    const from = '2026-12-01T00:00:00Z';
    expect(issueBadge({ isNew: true, status: 'unresolved', regressedAt: null }, from)).toBe('New');
    expect(issueBadge({ isNew: false, status: 'unresolved', regressedAt: '2026-12-01T10:00:00Z' }, from)).toBe(
      'Regressed',
    );
    expect(issueBadge({ isNew: false, status: 'unresolved', regressedAt: '2026-11-20T10:00:00Z' }, from)).toBeNull();
    expect(issueBadge({ isNew: false, status: 'ignored', regressedAt: '2026-12-01T10:00:00Z' }, from)).toBeNull();
  });

  it('gives each status a health colour', () => {
    expect(issueHealth({ status: 'resolved', regressedAt: null })).toBe('ok');
    expect(issueHealth({ status: 'ignored', regressedAt: null })).toBe('idle');
    expect(issueHealth({ status: 'unresolved', regressedAt: null })).toBe('watch');
    expect(issueHealth({ status: 'unresolved', regressedAt: '2026-12-01T10:00:00Z' })).toBe('critical');
  });

  it('shows the versions an issue spans', () => {
    expect(versionSpan(null, null)).toBeNull();
    expect(versionSpan('2.5.0', '2.5.0')).toBe('2.5.0');
    expect(versionSpan('2.5.0', '2.5.1')).toBe('2.5.0 → 2.5.1');
    expect(versionSpan(null, '2.5.1')).toBe('2.5.1');
  });

  it('scales sparklines and previews stacks', () => {
    expect(sparkline([0, 2, 4])).toEqual([0, 0.5, 1]);
    expect(sparkline([0, 0])).toEqual([0, 0]);
    expect(stackPreview('a\nb\n\nc', 2)).toBe('a\nb\n… 1 more line');
    expect(stackPreview(null)).toBe('');
  });
});
