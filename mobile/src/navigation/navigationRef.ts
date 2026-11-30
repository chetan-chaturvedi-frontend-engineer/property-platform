import { createNavigationContainerRef } from '@react-navigation/native';
import { RootStackParamList } from './types';

/** For navigating from outside a screen, e.g. when a push notification is tapped. */
export const navigationRef = createNavigationContainerRef<RootStackParamList>();

const readyListeners = new Set<() => void>();

export function markNavigationReady(): void {
  readyListeners.forEach(listener => listener());
}

export function onNavigationReady(listener: () => void): () => void {
  readyListeners.add(listener);
  return () => {
    readyListeners.delete(listener);
  };
}
