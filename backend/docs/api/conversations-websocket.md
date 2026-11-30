# Chat WebSocket (real-time enquiry chat)

Live delivery for the conversations in `conversations.md`. REST stays the source of truth and the fallback: both paths call
the same `ConversationService`, so a message sent over REST is pushed to open sockets and one sent over the socket is
visible to `GET /conversations/{id}/messages`.

## Connecting

`GET wss://<host>/api/v1/ws/chat` (production: `wss://16-4-126-93.sslip.io/api/v1/ws/chat`), a normal WebSocket upgrade with

```
Authorization: Bearer <accessToken>
```

The same access token as the REST API, checked by the same security chain (signature, expiry, issuer, audience, active
session). No token, an invalid, expired or revoked one: **401** on the upgrade, no socket. A caller without
`CONVERSATION_LIST` and `MESSAGE_LIST`: **403**. The token is never accepted in the URL (URLs end up in proxy logs).
Browsers may only connect from an origin in `app.security.cors.allowed-origins`; the mobile app sends no `Origin`.

Access tokens live 15 minutes, but a socket outlives that. The token is re-validated on every incoming frame and every
30 seconds; when it expired or the session was revoked (logout, password reset, blocked user) the server closes the socket
with code **4401** `token_expired`. The client refreshes the token (`POST /auth/refresh`) and reconnects. At most 5 sockets
per user (several devices); the oldest is closed with **4408** `too_many_connections`.

## Frames

Text frames, one JSON object each, at most 16 KB (larger closes the socket with **1009**); binary frames are rejected.
Message bodies are validated exactly like REST: 1 to 2000 characters, trimmed, not blank.

### Client to server

| `type` | Fields | Effect |
|---|---|---|
| `send` | `conversationId`, `body`, optional `clientId` (max 64 chars, echoed back) | sends a message; answered with `ack` |
| `read` | `conversationId` | marks the conversation read for the caller (idempotent) |
| `ping` | none | answered with `pong`; send one every ~25 s to keep proxies from idling the socket |

### Server to client

| `type` | Fields | When |
|---|---|---|
| `ready` | `unread` | right after connecting: the caller's total unread count (the badge) |
| `ack` | `clientId`, `message` | the `send` with that `clientId` was stored |
| `message` | `message` | a new message in one of the caller's conversations, including the caller's own sent from another device or over REST. `message.mine` is the caller's point of view |
| `read` | `conversationId`, `byMe` | the conversation was read: `byMe: true` by the caller (another device), `false` by the other party (read receipt) |
| `unread` | `unread` | the caller's new total, after every `message` and every `read` |
| `error` | `code`, `message`, `clientId?`, `retryAfterSeconds?` | a frame was refused; the socket stays open |
| `pong` | none | answer to `ping` |

`message` is the REST `MessageResponse`: `{ "id": 31, "conversationId": 4, "mine": false, "body": "...", "createdAt": "..." }`.
The sender gets both the `ack` and a `message` frame for the same id, so clients de-duplicate by `message.id`.
A first message that starts a conversation (`POST /conversations`) is pushed the same way; a `message` for a conversation
the client does not know means the inbox should be refetched.

### Error codes

| `code` | Meaning |
|---|---|
| `invalid_payload` | not JSON, unknown `type`, missing or non-positive `conversationId`, blank, missing or over-long `body` |
| `conversation_not_found` | unknown conversation or the caller is not a participant (never distinguishable) |
| `conversation_action_forbidden` | the caller's role lacks the permission |
| `rate_limited` | sends and reads share the REST write budget (`message-write-user`, 600 per hour); `retryAfterSeconds` says when to retry |
| `internal_error` | unexpected; retry over REST |

### Close codes

`4401` token expired or session revoked (refresh, then reconnect), `4408` too many connections, `1009` frame too big,
`1011`/`1006` server or network trouble (reconnect with backoff).

## Behind Caddy

`reverse_proxy` in Caddy 2 proxies WebSocket upgrades automatically, so the existing `handle /api/*` block already carries
`/api/v1/ws/chat` and **no Caddy change is needed**. Caddy keeps the connection open without an idle timeout, so the app's
~25 s `ping` is only there to detect dead networks. Restarting the Spring service drops all sockets (close 1012/1006);
clients reconnect on their own.

## Single instance

Open sockets are held in memory, like the rate limiter. Before running more than one backend instance, fan chat events out
through a shared broker (Redis pub/sub or a STOMP broker relay) so a message reaches sockets on other instances.
