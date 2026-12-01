import { describe, expect, it } from 'vitest';
import { badgeCount, documentTitle, isStaleBundleError } from './appErrors';

describe('isStaleBundleError', () => {
  it('recognises the messages of Chrome, Firefox and Safari', () => {
    expect(isStaleBundleError(new TypeError('Failed to fetch dynamically imported module: /assets/Logs-1a2b.js'))).toBe(
      true,
    );
    expect(isStaleBundleError(new TypeError('error loading dynamically imported module'))).toBe(true);
    expect(isStaleBundleError(new TypeError('Importing a module script failed.'))).toBe(true);
  });

  it('does not treat other errors as an update', () => {
    expect(isStaleBundleError(new Error('Cannot read properties of undefined'))).toBe(false);
    expect(isStaleBundleError(undefined)).toBe(false);
  });
});

describe('documentTitle', () => {
  it('joins screen, organization and product', () => {
    expect(documentTitle('Incidents', 'Acme')).toBe('Incidents · Acme · PulseOps');
    expect(documentTitle('Sign in')).toBe('Sign in · PulseOps');
    expect(documentTitle()).toBe('PulseOps');
  });
});

describe('badgeCount', () => {
  it('hides zero and marks cut-off lists', () => {
    expect(badgeCount(0, false)).toBeNull();
    expect(badgeCount(3, false)).toBe('3');
    expect(badgeCount(50, true)).toBe('50+');
  });
});
