import { ApiChatMessage } from '../../types/api';

/** Frames pushed by the backend, see backend/docs/api/conversations-websocket.md. */
export type ChatEvent =
  | { type: 'ready'; unread: number }
  | { type: 'message'; message: ApiChatMessage }
  | { type: 'ack'; clientId?: string; message: ApiChatMessage }
  | { type: 'read'; conversationId: number; byMe: boolean }
  | { type: 'unread'; unread: number }
  | { type: 'error'; code: string; message: string; clientId?: string; retryAfterSeconds?: number }
  | { type: 'pong' };

export type ChatOutbound =
  | { type: 'send'; conversationId: number; body: string; clientId: string }
  | { type: 'read'; conversationId: number }
  | { type: 'ping' };

export type ChatSocketStatus = 'idle' | 'connecting' | 'open' | 'reconnecting';

/** The slice of the WebSocket API the client uses (React Native's built-in WebSocket satisfies it). */
export interface SocketLike {
  onopen: (() => void) | null;
  onmessage: ((event: { data: unknown }) => void) | null;
  onclose: ((event: { code: number }) => void) | null;
  onerror: (() => void) | null;
  send(data: string): void;
  close(code?: number): void;
}

export interface ChatSocketDeps {
  url: string;
  createSocket: (url: string, headers: Record<string, string>) => SocketLike;
  getToken: () => Promise<string | null>;
  /** Exchanges the refresh token; null when it failed (offline) or the session is gone. */
  refreshToken: () => Promise<string | null>;
  /** Expiry of a token in epoch ms, undefined when unreadable. */
  tokenExpiryMs: (token: string) => number | undefined;
  now?: () => number;
  random?: () => number;
}

/** The socket cannot deliver right now (closed, dropped or no answer): fall back to REST. */
export class SocketUnavailableError extends Error {
  constructor() {
    super('Chat socket unavailable');
    this.name = 'SocketUnavailableError';
  }
}

/** The server refused a frame, e.g. `rate_limited` or `invalid_payload`; REST would refuse it the same way. */
export class SocketRejectedError extends Error {
  constructor(
    message: string,
    public readonly code: string,
  ) {
    super(message);
    this.name = 'SocketRejectedError';
  }
}

export const SEND_TIMEOUT_MS = 8000;
export const BACKOFF_BASE_MS = 1000;
export const BACKOFF_MAX_MS = 30_000;
export const PING_INTERVAL_MS = 25_000;
/** A socket that has said nothing for this long is dead (the server answers every ping). */
export const SILENCE_LIMIT_MS = 60_000;
const REFRESH_MARGIN_MS = 60_000;
/** Close code the server uses for an expired or revoked token. */
export const CLOSE_TOKEN_EXPIRED = 4401;

/** Delay before reconnect attempt number `attempt` (0-based): exponential, capped, with up to 50% jitter. */
export function backoffDelay(attempt: number, random: number): number {
  const exponential = Math.min(BACKOFF_MAX_MS, BACKOFF_BASE_MS * 2 ** attempt);
  return Math.round(exponential * (0.5 + random * 0.5));
}

/**
 * A self-healing connection to the chat socket: reconnects with backoff, refreshes the access token when it is
 * about to expire or the server rejected it, and keeps the connection alive with pings. It knows nothing about
 * React; callers listen for events and fall back to REST while `status` is not `open`.
 */
export class ChatSocketClient {
  private socket: SocketLike | undefined;
  private attempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | undefined;
  private pingTimer: ReturnType<typeof setInterval> | undefined;
  private lastReceived = 0;
  private needsRefresh = false;
  private running = false;
  /** Bumped on every connect/stop so callbacks of an abandoned socket are ignored. */
  private generation = 0;
  private current: ChatSocketStatus = 'idle';
  private readonly pending = new Map<string, { resolve: (m: ApiChatMessage) => void; reject: (e: Error) => void; timer: ReturnType<typeof setTimeout> }>();
  private nextClientId = 1;
  private readonly eventListeners = new Set<(event: ChatEvent) => void>();
  private readonly statusListeners = new Set<(status: ChatSocketStatus) => void>();

  constructor(private readonly deps: ChatSocketDeps) {}

  get status(): ChatSocketStatus {
    return this.current;
  }

  get isOpen(): boolean {
    return this.current === 'open';
  }

  start(): void {
    if (this.running) {
      return;
    }
    this.running = true;
    this.attempt = 0;
    this.connect();
  }

  stop(): void {
    this.running = false;
    this.generation += 1;
    this.clearTimers();
    this.detach();
    this.failPending();
    this.setStatus('idle');
  }

  /** E.g. the app returned to the foreground: skip the backoff wait and connect now unless already connected. */
  reconnectNow(): void {
    if (!this.running || this.current === 'open' || this.current === 'connecting') {
      return;
    }
    this.attempt = 0;
    this.clearTimers();
    this.connect();
  }

  subscribe(listener: (event: ChatEvent) => void): () => void {
    this.eventListeners.add(listener);
    return () => this.eventListeners.delete(listener);
  }

  onStatus(listener: (status: ChatSocketStatus) => void): () => void {
    this.statusListeners.add(listener);
    return () => this.statusListeners.delete(listener);
  }

  /** Returns false when the socket is not open, so the caller can use REST instead. */
  send(frame: ChatOutbound): boolean {
    if (!this.socket || this.current !== 'open') {
      return false;
    }
    try {
      this.socket.send(JSON.stringify(frame));
      return true;
    } catch {
      return false;
    }
  }

  /**
   * Sends a message over the socket and resolves with the stored message once the server acknowledges it. Rejects with
   * SocketUnavailableError when the caller should use REST instead, SocketRejectedError when the server refused it.
   */
  sendMessage(conversationId: number, body: string): Promise<ApiChatMessage> {
    return new Promise((resolve, reject) => {
      const clientId = `m${this.now()}-${this.nextClientId++}`;
      if (!this.send({ type: 'send', conversationId, body, clientId })) {
        reject(new SocketUnavailableError());
        return;
      }
      const timer = setTimeout(() => {
        this.pending.delete(clientId);
        reject(new SocketUnavailableError());
      }, SEND_TIMEOUT_MS);
      this.pending.set(clientId, { resolve, reject, timer });
    });
  }

  private settle(event: ChatEvent): void {
    if ((event.type !== 'ack' && event.type !== 'error') || !event.clientId) {
      return;
    }
    const waiting = this.pending.get(event.clientId);
    if (!waiting) {
      return;
    }
    this.pending.delete(event.clientId);
    clearTimeout(waiting.timer);
    if (event.type === 'ack') {
      waiting.resolve(event.message);
    } else {
      waiting.reject(new SocketRejectedError(event.message, event.code));
    }
  }

  private failPending(): void {
    this.pending.forEach(waiting => {
      clearTimeout(waiting.timer);
      waiting.reject(new SocketUnavailableError());
    });
    this.pending.clear();
  }

  private async connect(): Promise<void> {
    const generation = ++this.generation;
    this.setStatus(this.attempt === 0 ? 'connecting' : 'reconnecting');
    const token = await this.freshToken();
    if (generation !== this.generation || !this.running) {
      return;
    }
    if (!token) {
      this.needsRefresh = true;
      this.scheduleReconnect();
      return;
    }
    let socket: SocketLike;
    try {
      socket = this.deps.createSocket(this.deps.url, { Authorization: `Bearer ${token}` });
    } catch {
      this.needsRefresh = true;
      this.scheduleReconnect();
      return;
    }
    this.socket = socket;
    socket.onopen = () => {
      if (generation === this.generation) {
        this.lastReceived = this.now();
        this.needsRefresh = false;
        this.setStatus('open');
        this.startPing();
      }
    };
    socket.onmessage = event => {
      if (generation === this.generation) {
        this.lastReceived = this.now();
        this.receive(event.data);
      }
    };
    socket.onerror = () => undefined; // onclose always follows
    socket.onclose = event => {
      if (generation !== this.generation) {
        return;
      }
      // Closed before it ever opened is how a rejected token (401) looks on mobile.
      if (this.current !== 'open' || event.code === CLOSE_TOKEN_EXPIRED) {
        this.needsRefresh = true;
      }
      const wasOpen = this.current === 'open';
      this.socket = undefined;
      this.clearTimers();
      this.failPending();
      if (wasOpen) {
        this.attempt = 0;
      }
      this.scheduleReconnect();
    };
  }

  private async freshToken(): Promise<string | null> {
    const token = await this.deps.getToken();
    const expiry = token ? this.deps.tokenExpiryMs(token) : undefined;
    const expiring = expiry !== undefined && expiry - this.now() < REFRESH_MARGIN_MS;
    if (!token || this.needsRefresh || expiring) {
      return (await this.deps.refreshToken()) ?? (expiring || !token ? null : token);
    }
    return token;
  }

  private scheduleReconnect(): void {
    if (!this.running) {
      return;
    }
    this.setStatus('reconnecting');
    const delay = backoffDelay(this.attempt, (this.deps.random ?? Math.random)());
    this.attempt += 1;
    this.reconnectTimer = setTimeout(() => this.connect(), delay);
  }

  private startPing(): void {
    this.pingTimer = setInterval(() => {
      if (this.now() - this.lastReceived > SILENCE_LIMIT_MS) {
        this.socket?.close(4000);
        return;
      }
      this.send({ type: 'ping' });
    }, PING_INTERVAL_MS);
  }

  private receive(data: unknown): void {
    if (typeof data !== 'string') {
      return;
    }
    let event: ChatEvent;
    try {
      event = JSON.parse(data) as ChatEvent;
    } catch {
      return;
    }
    if (event && typeof event.type === 'string') {
      this.settle(event);
      this.eventListeners.forEach(listener => listener(event));
    }
  }

  private setStatus(status: ChatSocketStatus): void {
    if (status !== this.current) {
      this.current = status;
      this.statusListeners.forEach(listener => listener(status));
    }
  }

  private clearTimers(): void {
    clearTimeout(this.reconnectTimer);
    clearInterval(this.pingTimer);
    this.reconnectTimer = undefined;
    this.pingTimer = undefined;
  }

  private detach(): void {
    const socket = this.socket;
    this.socket = undefined;
    if (socket) {
      socket.onopen = socket.onmessage = socket.onclose = socket.onerror = null;
      try {
        socket.close(1000);
      } catch {
        // already closed
      }
    }
  }

  private now(): number {
    return (this.deps.now ?? Date.now)();
  }
}
