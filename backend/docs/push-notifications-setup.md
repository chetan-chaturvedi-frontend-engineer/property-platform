# Push notification setup

The code is in place; push stays off until these steps are done. Nothing below goes into git: the three files are
secrets or project-specific, and the first two are git-ignored under `mobile/`.

| File | Where it goes | Secret? |
|---|---|---|
| `google-services.json` | `mobile/android/app/google-services.json` | project values; never commit |
| `GoogleService-Info.plist` | `mobile/ios/PropertyProApp/GoogleService-Info.plist` | project values; never commit |
| service account key JSON | server: `/etc/property-fcm.json` | **secret** |
| APNs auth key `.p8` | uploaded to Firebase only | **secret** |

## 1. Firebase project

1. In the [Firebase console](https://console.firebase.google.com), create a project (Analytics is not needed).
2. Add an **Android** app with package name `com.propertyproapp`, download `google-services.json` and save it as
   `mobile/android/app/google-services.json`.
3. Add an **iOS** app with the bundle id shown in Xcode (target `PropertyProApp` > Signing & Capabilities; the
   repository still has the React Native placeholder `org.reactjs.native.example.PropertyProApp`, so set your real one
   first), download
   `GoogleService-Info.plist` and save it as `mobile/ios/PropertyProApp/GoogleService-Info.plist`.
4. Check that **Firebase Cloud Messaging API (V1)** is enabled (Project settings > Cloud Messaging).

## 2. iOS (needs a paid Apple Developer account; a free team cannot sign an app with push)

1. In the Apple Developer portal, enable **Push Notifications** for the app id.
2. Keys > new key > **Apple Push Notifications service (APNs)**. Download the `.p8` once and note the Key ID and Team ID.
3. Firebase > Project settings > Cloud Messaging > your iOS app > **APNs Authentication Key**: upload the `.p8`.
4. Open `mobile/ios/PropertyProApp.xcworkspace`, drag `GoogleService-Info.plist` into the `PropertyProApp` group and
   tick the `PropertyProApp` target ("Copy items" off). Xcode records this in `project.pbxproj`; do not commit that
   change unless every developer and CI has the file, because the build fails when it is listed but missing.
5. `cd mobile/ios && bundle exec pod install` (or `pod install`).

The entitlement (`PropertyProApp.entitlements`, `aps-environment`) is already set; Xcode switches it to production
when it exports for TestFlight or the App Store.

## 3. Android

Nothing else: the Google services Gradle plugin applies itself when `google-services.json` is present. Rebuild with
`npm run android`. Without the file the app builds and runs, with push off.

## 4. Server

1. Firebase > Project settings > Service accounts > **Generate new private key**.
2. Copy it to the server (from your Mac), then restrict it to the service user:

```bash
scp ~/Downloads/<key>.json <user>@<server>:/tmp/property-fcm.json
```

```bash
sudo install -o root -g property -m 640 /tmp/property-fcm.json /etc/property-fcm.json && rm /tmp/property-fcm.json
```

   (Use the group of the user the `property` service runs as.)
3. Add to `/etc/property.env`:

```
FCM_CREDENTIALS_FILE=/etc/property-fcm.json
```

4. Deploy the new jar and `sudo systemctl restart property`. Flyway applies the two push migrations. The log says
   `Push notifications are on projectId=...`; `Push notifications are off: ...` explains why not.
5. The server needs outbound HTTPS to `oauth2.googleapis.com` and `fcm.googleapis.com`, and a correct clock.

## 5. Check on real devices

Sign in on a phone, allow notifications, then trigger an event for that account from another one (send a chat message,
or approve its property in the dashboard). Check it with the app open, in the background and swiped away, and that a
tap opens the right screen. Log out and confirm nothing more arrives. The iOS Simulator and emulators without Google
Play are not a substitute.

## Rollback

Unset `FCM_CREDENTIALS_FILE` and restart to switch push off. To roll the schema back, run
`U202611301010__add_push_notification_types.sql`, then `U202611301000__create_device_tokens.sql`
(see `../CLAUDE.md`), and deploy the previous jar.
