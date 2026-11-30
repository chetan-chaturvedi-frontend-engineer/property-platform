/** `https://host/api/v1` becomes `wss://host/api/v1/ws/chat` (plain http becomes ws for local development). */
export function chatSocketUrl(apiBaseUrl: string): string {
  return `${apiBaseUrl.replace(/\/+$/, '').replace(/^http/i, 'ws')}/ws/chat`;
}

/** Expiry of a JWT in epoch milliseconds, or undefined when the token cannot be read. Never verifies anything. */
export function tokenExpiryMs(token: string): number | undefined {
  try {
    const payload = token.split('.')[1];
    if (!payload) {
      return undefined;
    }
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/');
    const claims = JSON.parse((globalThis as unknown as { atob(data: string): string }).atob(base64 + '='.repeat((4 - (base64.length % 4)) % 4))) as { exp?: number };
    return typeof claims.exp === 'number' ? claims.exp * 1000 : undefined;
  } catch {
    return undefined;
  }
}
