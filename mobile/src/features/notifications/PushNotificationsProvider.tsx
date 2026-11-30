import React, { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, StyleSheet, View } from 'react-native';
import { navigationRef, onNavigationReady } from '../../navigation/navigationRef';
import { openTarget } from '../../navigation/openTarget';
import { pushService } from '../../services/pushService';
import { PushNotification } from '../../types';
import { resolveTap } from '../../utils/notificationRoute';
import { useAuth } from '../auth/AuthProvider';
import { useUnreadNotifications } from '../buyer/UnreadNotificationsProvider';
import { useUnreadMessages } from '../chat/UnreadMessagesProvider';
import { PushBanner } from './components/PushBanner';

const BANNER_MS = 6000;

/** True when the chat the push is about is already on screen. */
function isOpenChat(push: PushNotification): boolean {
  if (push.conversationId === undefined || !navigationRef.isReady()) {
    return false;
  }
  const route = navigationRef.getCurrentRoute();
  return route?.name === 'Chat' && (route.params as { id?: string } | undefined)?.id === String(push.conversationId);
}

/**
 * Push notifications for the signed-in user: asks permission and registers the device, shows pushes that arrive
 * while the app is open, and opens the right screen when one is tapped (also when the tap started the app).
 */
export function PushNotificationsProvider({ children }: { children: React.ReactNode }) {
  const { status, user } = useAuth();
  const { refresh: refreshNotifications } = useUnreadNotifications();
  const { refresh: refreshMessages } = useUnreadMessages();
  const userId = user?.id;
  const [tapped, setTapped] = useState<PushNotification | null>(null);
  const [banner, setBanner] = useState<PushNotification | null>(null);
  const [navReady, setNavReady] = useState(() => navigationRef.isReady());

  useEffect(() => {
    const stop = onNavigationReady(() => setNavReady(true));
    // The navigator is a child, so its effects run first: it may be ready before this subscription.
    if (navigationRef.isReady()) {
      setNavReady(true);
    }
    return stop;
  }, []);

  // Register after sign-in, again when the token rotates, and on return to the app until it has worked once (the
  // user may have allowed notifications in the system settings meanwhile, or been offline).
  useEffect(() => {
    if (status !== 'signedIn') {
      return;
    }
    let active = true;
    let registered = false;
    async function register(allowed: () => Promise<boolean>) {
      try {
        if ((await allowed()) && active) {
          await pushService.register();
          registered = true;
        }
      } catch {
        // Offline, or no APNs token yet: tried again on the next return to the app.
      }
    }
    register(pushService.requestPermission);
    const stopWatching = pushService.watchToken();
    const appState = AppState.addEventListener('change', state => {
      if (state === 'active' && !registered) {
        // Only checks: closing the permission dialog also lands here, and must not open it again.
        register(pushService.hasPermission);
      }
    });
    return () => {
      active = false;
      stopWatching();
      appState.remove();
    };
  }, [status, userId]);

  // Taps: from the background, and the one that started the app.
  useEffect(() => {
    let active = true;
    const stop = pushService.onOpened(setTapped);
    pushService
      .initial()
      .then(push => {
        if (active && push) {
          setTapped(push);
        }
      })
      .catch(() => undefined);
    return () => {
      active = false;
      stop();
    };
  }, []);

  useEffect(() => {
    if (!tapped || !navReady) {
      return;
    }
    const result = resolveTap(tapped, { status, userId });
    if (result === 'wait') {
      return;
    }
    setTapped(null);
    if (result !== 'ignore') {
      openTarget(navigationRef, result);
      refreshNotifications();
    }
  }, [tapped, navReady, status, userId, refreshNotifications]);

  const received = useRef<(push: PushNotification) => void>(() => undefined);
  received.current = push => {
    if (status !== 'signedIn' || (push.userId !== undefined && push.userId !== userId)) {
      return;
    }
    refreshNotifications();
    if (push.kind === 'new_message') {
      refreshMessages();
    }
    if (!isOpenChat(push)) {
      setBanner(push);
    }
  };
  useEffect(() => pushService.onForeground(push => received.current(push)), []);

  useEffect(() => {
    if (!banner) {
      return;
    }
    const timer = setTimeout(() => setBanner(null), BANNER_MS);
    return () => clearTimeout(timer);
  }, [banner]);

  useEffect(() => {
    if (status !== 'signedIn') {
      setBanner(null);
    }
  }, [status]);

  const openBanner = useCallback(() => {
    setTapped(banner);
    setBanner(null);
  }, [banner]);

  return (
    <View style={styles.fill}>
      {children}
      {banner ? <PushBanner push={banner} onPress={openBanner} onDismiss={() => setBanner(null)} /> : null}
    </View>
  );
}

const styles = StyleSheet.create({ fill: { flex: 1 } });
