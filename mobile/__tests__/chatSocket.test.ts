import {
  BACKOFF_MAX_MS,
  backoffDelay,
  ChatEvent,
  ChatSocketClient,
  PING_INTERVAL_MS,
  SEND_TIMEOUT_MS,
  SILENCE_LIMIT_MS,
  SocketLike,
  SocketRejectedError,
  SocketUnavailableError,
} from '../src/services/realtime/chatSocket';
import { chatSocketUrl, tokenExpiryMs } from '../src/utils/socketUrl';

class FakeSocket implements SocketLike {
  onopen: (() => void) | null = null;
  onmessage: ((event: { data: unknown }) => void) | null = null;
  onclose: ((event: { code: number }) => void) | null = null;
  onerror: (() => void) | null = null;
  sent: string[] = [];
  closedWith?: number;
  constructor(readonly url: string, readonly headers: Record<string, string>) {}
  send(data: string) { this.sent.push(data); }
  close(code?: number) { this.closedWith = code; }
  open() { this.onopen?.(); }
  push(frame: object) { this.onmessage?.({ data: JSON.stringify(frame) }); }
  drop(code = 1006) { this.onclose?.({ code }); }
}

const flush = async () => { for (let i = 0; i < 5; i++) { await Promise.resolve(); } };

function setup(overrides: { tokens?: string[]; refresh?: () => Promise<string | null>; expiry?: (t: string) => number | undefined } = {}) {
  const sockets: FakeSocket[] = [];
  const tokens = overrides.tokens ?? ['access-1'];
  const getToken = jest.fn(() => Promise.resolve(tokens[0] ?? null));
  const refreshToken = jest.fn(overrides.refresh ?? (() => Promise.resolve('access-2')));
  const client = new ChatSocketClient({
    url: 'wss://host/api/v1/ws/chat',
    createSocket: (url, headers) => { const s = new FakeSocket(url, headers); sockets.push(s); return s; },
    getToken,
    refreshToken,
    tokenExpiryMs: overrides.expiry ?? (() => undefined),
    random: () => 1,
  });
  return { client, sockets, getToken, refreshToken };
}

beforeEach(() => jest.useFakeTimers());
afterEach(() => jest.useRealTimers());

describe('backoffDelay', () => {
  it('grows exponentially, is capped and jittered', () => {
    expect(backoffDelay(0, 1)).toBe(1000);
    expect(backoffDelay(1, 1)).toBe(2000);
    expect(backoffDelay(3, 0)).toBe(4000);
    expect(backoffDelay(20, 1)).toBe(BACKOFF_MAX_MS);
  });
});

describe('socket url and token expiry', () => {
  it('maps the API base url to the socket url', () => {
    expect(chatSocketUrl('https://16-4-126-93.sslip.io/api/v1')).toBe('wss://16-4-126-93.sslip.io/api/v1/ws/chat');
    expect(chatSocketUrl('http://localhost:8080/api/v1/')).toBe('ws://localhost:8080/api/v1/ws/chat');
  });

  it('reads the exp claim without verifying and tolerates junk', () => {
    const payload = 'eyJleHAiOiAxODAwMDAwMDAwfQ'; // {"exp":1800000000}, unpadded base64url
    expect(tokenExpiryMs(`h.${payload}.s`)).toBe(1_800_000_000_000);
    expect(tokenExpiryMs('garbage')).toBeUndefined();
    expect(tokenExpiryMs('a.!!!.c')).toBeUndefined();
  });
});

describe('ChatSocketClient', () => {
  it('connects with the bearer token and reports open', async () => {
    const { client, sockets } = setup();
    const statuses: string[] = [];
    client.onStatus(s => statuses.push(s));
    client.start();
    await flush();
    expect(sockets[0].headers).toEqual({ Authorization: 'Bearer access-1' });
    sockets[0].open();
    expect(client.isOpen).toBe(true);
    expect(statuses).toEqual(['connecting', 'open']);
  });

  it('delivers frames to subscribers and ignores junk', async () => {
    const { client, sockets } = setup();
    const events: ChatEvent[] = [];
    client.subscribe(e => events.push(e));
    client.start();
    await flush();
    sockets[0].open();
    sockets[0].push({ type: 'unread', unread: 3 });
    sockets[0].onmessage?.({ data: 'not json' });
    sockets[0].onmessage?.({ data: 42 });
    expect(events).toEqual([{ type: 'unread', unread: 3 }]);
  });

  it('reconnects with growing backoff after drops and resets once it was open', async () => {
    const { client, sockets } = setup();
    client.start();
    await flush();
    sockets[0].drop(); // never opened
    expect(client.status).toBe('reconnecting');
    jest.advanceTimersByTime(999);
    expect(sockets).toHaveLength(1);
    jest.advanceTimersByTime(1);
    await flush();
    expect(sockets).toHaveLength(2);
    sockets[1].drop();
    jest.advanceTimersByTime(2000);
    await flush();
    expect(sockets).toHaveLength(3);
    sockets[2].open();
    sockets[2].drop(1006);
    jest.advanceTimersByTime(1000); // reset to the first step
    await flush();
    expect(sockets).toHaveLength(4);
  });

  it('refreshes the token after a rejected handshake or a 4401 close, not after a plain drop', async () => {
    const { client, sockets, refreshToken } = setup();
    client.start();
    await flush();
    sockets[0].open();
    sockets[0].drop(1006);
    jest.advanceTimersByTime(1000);
    await flush();
    expect(refreshToken).not.toHaveBeenCalled();
    sockets[1].open();
    sockets[1].drop(4401);
    jest.advanceTimersByTime(1000);
    await flush();
    expect(refreshToken).toHaveBeenCalledTimes(1);
    expect(sockets[2].headers.Authorization).toBe('Bearer access-2');
    sockets[2].drop(1006); // handshake failed: looks like a 401
    jest.advanceTimersByTime(2000);
    await flush();
    expect(refreshToken).toHaveBeenCalledTimes(2);
  });

  it('refreshes a token that is about to expire before connecting, and waits when refresh fails', async () => {
    const now = Date.now();
    const { client, sockets, refreshToken } = setup({ expiry: () => now + 10_000, refresh: () => Promise.resolve(null) });
    client.start();
    await flush();
    expect(refreshToken).toHaveBeenCalled();
    expect(sockets).toHaveLength(0);
    expect(client.status).toBe('reconnecting');
  });

  it('pings while open and drops a socket that went silent', async () => {
    const { client, sockets } = setup();
    client.start();
    await flush();
    sockets[0].open();
    jest.advanceTimersByTime(PING_INTERVAL_MS);
    expect(sockets[0].sent).toEqual([JSON.stringify({ type: 'ping' })]);
    sockets[0].push({ type: 'pong' });
    jest.advanceTimersByTime(SILENCE_LIMIT_MS + PING_INTERVAL_MS);
    expect(sockets[0].closedWith).toBe(4000);
  });

  it('stop closes the socket and never reconnects', async () => {
    const { client, sockets } = setup();
    client.start();
    await flush();
    sockets[0].open();
    client.stop();
    expect(client.status).toBe('idle');
    sockets[0].drop();
    jest.advanceTimersByTime(60_000);
    await flush();
    expect(sockets).toHaveLength(1);
  });

  it('reconnectNow skips the backoff wait', async () => {
    const { client, sockets } = setup();
    client.start();
    await flush();
    sockets[0].drop();
    client.reconnectNow();
    await flush();
    expect(sockets).toHaveLength(2);
  });

  it('send returns false when not open so callers fall back to REST', async () => {
    const { client, sockets } = setup();
    expect(client.send({ type: 'ping' })).toBe(false);
    client.start();
    await flush();
    sockets[0].open();
    expect(client.send({ type: 'read', conversationId: 4 })).toBe(true);
  });

  describe('sendMessage', () => {
    const stored = { id: 9, conversationId: 4, mine: true, body: 'hi', createdAt: '2026-11-25T10:00:00Z' };

    async function open() {
      const ctx = setup();
      ctx.client.start();
      await flush();
      ctx.sockets[0].open();
      return ctx;
    }

    it('resolves with the acknowledged message', async () => {
      const { client, sockets } = await open();
      const promise = client.sendMessage(4, 'hi');
      const frame = JSON.parse(sockets[0].sent[0]);
      expect(frame).toMatchObject({ type: 'send', conversationId: 4, body: 'hi' });
      sockets[0].push({ type: 'ack', clientId: frame.clientId, message: stored });
      await expect(promise).resolves.toEqual(stored);
    });

    it('rejects with the server error', async () => {
      const { client, sockets } = await open();
      const promise = client.sendMessage(4, 'hi');
      const { clientId } = JSON.parse(sockets[0].sent[0]);
      sockets[0].push({ type: 'error', clientId, code: 'rate_limited', message: 'Slow down' });
      await expect(promise).rejects.toMatchObject({ code: 'rate_limited', message: 'Slow down' });
      await expect(promise).rejects.toBeInstanceOf(SocketRejectedError);
    });

    it('is unavailable when closed, on timeout and when the socket drops mid-send', async () => {
      const closed = setup();
      await expect(closed.client.sendMessage(4, 'hi')).rejects.toBeInstanceOf(SocketUnavailableError);

      const timeout = await open();
      const slow = timeout.client.sendMessage(4, 'hi');
      jest.advanceTimersByTime(SEND_TIMEOUT_MS);
      await expect(slow).rejects.toBeInstanceOf(SocketUnavailableError);

      const dropped = await open();
      const pending = dropped.client.sendMessage(4, 'hi');
      dropped.sockets[0].drop();
      await expect(pending).rejects.toBeInstanceOf(SocketUnavailableError);
    });
  });
});
