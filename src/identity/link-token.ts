// The token of an emailed link (contract/email.md 3 and 14). A link is {origin}{path}#{token}: the
// fragment never reaches the server, its access log or a Referer. This module reads it once, as
// the application starts and before anything else runs, removes it from the address bar and the
// history entry, and keeps it in memory only: never in storage, a query, a log or router state.
// The page of that path then takes it and sends it in the body of one POST.

export const linkPaths = ['/auth/verify-email', '/auth/set-password', '/auth/confirm-email', '/email/opt-out'] as const;
export type LinkPath = (typeof linkPaths)[number];

let held: { path: LinkPath; token: string } | null = null;

/** Reads and removes the fragment of a link page. Called once, before the router starts. */
export function captureLinkToken(location: Pick<Location, 'pathname' | 'search' | 'hash'> = window.location, history: Pick<History, 'replaceState' | 'state'> = window.history): void {
  const path = linkPaths.find(p => p === location.pathname);
  if (!path || location.hash.length < 2) return;
  const token = location.hash.slice(1);
  // The same entry, without its fragment: Back does not bring the token back either.
  history.replaceState(history.state, '', location.pathname + location.search);
  // The fragment is the whole token; it is sent as typed, and the server decides (email.md 3).
  held = { path, token };
}

/** The token captured for this page, if any. It stays until used or replaced. */
export function linkTokenFor(path: LinkPath): string | null {
  return held && held.path === path ? held.token : null;
}

/** Forgets the token once its request has been answered. */
export function forgetLinkToken(): void {
  held = null;
}
