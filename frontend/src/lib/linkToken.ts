/**
 * Reads the one-time token of an emailed link (verification, password reset).
 *
 * Links carry the token after `#` (`/reset-password#token=…`): the part after `#` is never sent to
 * a server, so it cannot end up in web-server or proxy access logs. Older links with `?token=` keep
 * working. Once read, the token is removed from the address bar so it does not stay in the history.
 */
export function readLinkToken(location: { hash: string; search: string }): string {
  const fromHash = new URLSearchParams(location.hash.replace(/^#/, '')).get('token');
  const fromQuery = new URLSearchParams(location.search).get('token');
  return (fromHash ?? fromQuery ?? '').trim();
}

/** Drops query and fragment from the current address without reloading or adding a history entry. */
export function forgetLinkToken(): void {
  try {
    window.history.replaceState(window.history.state, '', window.location.pathname);
  } catch {
    // Some embedded browsers forbid history changes; the token is single-use anyway.
  }
}
