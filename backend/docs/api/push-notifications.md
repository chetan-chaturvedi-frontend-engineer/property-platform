# Push notifications API

Base path `/api/v1`. Pushes go through Firebase Cloud Messaging (FCM HTTP v1; iOS through APNs). Server setup:
`../push-notifications-setup.md`.

The server pushes **every in-app notification** it creates (see `notifications.md` for the events) to the recipient's
registered devices, after the originating transaction committed and off the request thread. Delivery is best effort:
a failed push is not retried, and the in-app notification is the record.

## Devices

Both need `Authorization: Bearer <accessToken>` (otherwise **401**). The user and the login session come from the
token. Writes are rate limited (120 per hour per user, **429**).

| Method | Path | Body | Result |
|---|---|---|---|
| POST | `/device-tokens` | `{ "token": "<FCM token>", "platform": "android" }` | **204**. Needs `NOTIFICATION_LIST` (**403** `notification_action_forbidden`) |
| POST | `/device-tokens/unregister` | `{ "token": "<FCM token>" }` | **204**, also when the token is unknown or someone else's (nothing happens then) |

`token`: required, at most 512 characters, no whitespace. `platform`: `android` or `ios`. Invalid input is **400** with
`errors`. The token is never returned, and is sent only in request bodies.

- Register after login, on every app start while signed in, and whenever FCM rotates the token. Idempotent.
- A token registered by another account moves to the caller (someone else signed in on that phone).
- One login session keeps one token; a user keeps at most 10 devices (the oldest are dropped).
- A device receives pushes only while the session that registered it is live: logout, password change or reset,
  session expiry and blocking the account stop them at once, even if `unregister` was never called. Register again
  after the next login.
- Tokens FCM reports as unregistered or malformed are deleted.

## User settings

No push when `notificationEnabled = false` (no notification is created at all) or `pushNotifications = false` (the
in-app notification is still created). Users without saved settings receive pushes.

## Message

```json
{ "notification": { "title": "Site visit confirmed", "body": "The visit to Green Acres on 24 Dec 2026 at 2:00 PM is confirmed." },
  "data": { "type": "site_visit_updated", "notificationId": "42", "userId": "7", "propertyId": "25", "visitId": "7", "relation": "visitor" } }
```

`data` values are strings. `type`, `notificationId` and `userId` (the recipient) are always present; the other ids
depend on the type (see `notifications.md`). Android priority is `HIGH`; iOS gets the default sound. No badge number is
set. The text is the in-app notification's text, so a `new_message` push shows a preview of the message.

When push is not configured on the server, registration still succeeds and nothing is sent.
