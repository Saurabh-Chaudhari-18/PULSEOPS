/**
 * After a new version is deployed, a tab opened earlier asks for code files that no longer
 * exist. Browsers word this differently; all of them mean "reload to get the new version".
 */
export function isStaleBundleError(error: unknown): boolean {
  const text = error instanceof Error ? `${error.name} ${error.message}` : typeof error === 'string' ? error : '';
  return /dynamically imported module|Importing a module script failed|error loading dynamically imported|ChunkLoadError|Loading chunk [\w-]+ failed/i.test(
    text,
  );
}

/** Title for the browser tab: the screen, the organization, then the product. */
export function documentTitle(page?: string, organization?: string): string {
  return [page, organization, 'PulseOps'].filter((part) => part && part.trim()).join(' · ');
}

/** "50+" when a list was cut off, the number otherwise, nothing for zero. */
export function badgeCount(count: number, more: boolean): string | null {
  if (count <= 0) return null;
  return more ? `${count}+` : String(count);
}
