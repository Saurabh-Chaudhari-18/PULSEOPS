import { describe, expect, it } from 'vitest';
import { readLinkToken } from './linkToken';

describe('readLinkToken', () => {
  it('reads the token from the fragment, where servers never see it', () => {
    expect(readLinkToken({ hash: '#token=abc123', search: '' })).toBe('abc123');
  });

  it('still accepts links with the token in the query string', () => {
    expect(readLinkToken({ hash: '', search: '?token=old456' })).toBe('old456');
  });

  it('prefers the fragment and copes with a missing token', () => {
    expect(readLinkToken({ hash: '#token=new', search: '?token=old' })).toBe('new');
    expect(readLinkToken({ hash: '', search: '' })).toBe('');
  });
});
