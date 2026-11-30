import { PermissionsAndroid, Platform } from 'react-native';
import { getApps } from '@react-native-firebase/app';
import {
  AuthorizationStatus,
  deleteToken,
  getInitialNotification,
  getMessaging,
  getToken,
  hasPermission,
  onMessage,
  onNotificationOpenedApp,
  onTokenRefresh,
  requestPermission,
  setBackgroundMessageHandler,
} from '@react-native-firebase/messaging';
import { PushNotification } from '../types';
import { apiClient } from './api/apiClient';
import { RemotePush, toPush } from './mappers/pushMapper';

/** Sign-out never waits longer than this for Firebase, e.g. when offline. */
const DELETE_TOKEN_TIMEOUT_MS = 3000;
const ANDROID_RUNTIME_PERMISSION_API = 33;

const granted = (status: number) => status === AuthorizationStatus.AUTHORIZED || status === AuthorizationStatus.PROVISIONAL;

type Listener = (push: PushNotification) => void;

/** The token the server knows for this installation, so sign-out can remove it. */
let registeredToken: string | undefined;

/** False in builds without google-services.json / GoogleService-Info.plist: every call then does nothing. */
function available(): boolean {
  try {
    return getApps().length > 0;
  } catch {
    return false;
  }
}

const forward = (listener: Listener) => async (message: RemotePush) => {
  const push = toPush(message);
  if (push) {
    listener(push);
  }
};

async function send(token: string): Promise<void> {
  await apiClient.post<void>('/device-tokens', { token, platform: Platform.OS === 'ios' ? 'ios' : 'android' });
  registeredToken = token;
}

/** Firebase Cloud Messaging and the backend's device registration. Tokens are never logged. */
export const pushService = {
  available,

  /** Asks to show notifications; the system shows its prompt only the first time. */
  async requestPermission(): Promise<boolean> {
    if (!available()) {
      return false;
    }
    if (Platform.OS === 'android') {
      if (Number(Platform.Version) < ANDROID_RUNTIME_PERMISSION_API) {
        return true;
      }
      const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS);
      return result === PermissionsAndroid.RESULTS.GRANTED;
    }
    return granted(await requestPermission(getMessaging()));
  },

  /** Whether notifications are allowed, without ever prompting. */
  async hasPermission(): Promise<boolean> {
    if (!available()) {
      return false;
    }
    if (Platform.OS === 'android') {
      return (
        Number(Platform.Version) < ANDROID_RUNTIME_PERMISSION_API ||
        PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS)
      );
    }
    return granted(await hasPermission(getMessaging()));
  },

  /** Registers this device for the signed-in user. */
  async register(): Promise<void> {
    if (available()) {
      await send(await getToken(getMessaging()));
    }
  },

  /** Re-registers when Firebase rotates the token. Returns the unsubscribe function. */
  watchToken(): () => void {
    if (!available()) {
      return () => undefined;
    }
    return onTokenRefresh(getMessaging(), token => {
      send(token).catch(() => undefined);
    });
  },

  /**
   * Removes this device on sign-out (best effort, never throws). The server also stops pushing to a logged-out
   * session, and deleting the Firebase token stops delivery even when neither request gets through.
   */
  async unregister(): Promise<void> {
    if (!available()) {
      return;
    }
    const token = registeredToken;
    registeredToken = undefined;
    if (token) {
      await apiClient.post<void>('/device-tokens/unregister', { token }).catch(() => undefined);
    }
    let timer: ReturnType<typeof setTimeout> | undefined;
    await Promise.race([
      Promise.resolve(deleteToken(getMessaging())).catch(() => undefined),
      new Promise<void>(resolve => {
        timer = setTimeout(resolve, DELETE_TOKEN_TIMEOUT_MS);
      }),
    ]);
    clearTimeout(timer);
  },

  /** Pushes that arrive while the app is open; the system shows nothing for these. */
  onForeground(listener: Listener): () => void {
    return available() ? onMessage(getMessaging(), forward(listener)) : () => undefined;
  },

  /** Taps on a notification while the app was in the background. */
  onOpened(listener: Listener): () => void {
    return available() ? onNotificationOpenedApp(getMessaging(), forward(listener)) : () => undefined;
  },

  /** The notification whose tap started the app, if that is how it started. */
  async initial(): Promise<PushNotification | null> {
    return available() ? toPush(await getInitialNotification(getMessaging())) : null;
  },

  /** The system displays background notifications itself; Firebase still requires a handler. */
  registerBackgroundHandler(): void {
    if (available()) {
      setBackgroundMessageHandler(getMessaging(), async () => undefined);
    }
  },
};
