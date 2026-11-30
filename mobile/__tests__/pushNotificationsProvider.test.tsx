import React from 'react';
import { AppState, AppStateStatus, Text } from 'react-native';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { PushNotificationsProvider } from '../src/features/notifications/PushNotificationsProvider';
import { markNavigationReady, navigationRef } from '../src/navigation/navigationRef';
import { pushService } from '../src/services/pushService';
import { PushNotification } from '../src/types';

let mockStatus = 'signedIn';
const mockRefreshNotifications = jest.fn();
const mockRefreshMessages = jest.fn();
jest.mock('../src/features/auth/AuthProvider', () => ({
  useAuth: () => ({ status: mockStatus, user: mockStatus === 'signedIn' ? { id: 7 } : null }),
}));
jest.mock('../src/features/buyer/UnreadNotificationsProvider', () => ({
  useUnreadNotifications: () => ({ refresh: mockRefreshNotifications }),
}));
jest.mock('../src/features/chat/UnreadMessagesProvider', () => ({
  useUnreadMessages: () => ({ refresh: mockRefreshMessages }),
}));
jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ top: 0 }) }));
jest.mock('../src/services/pushService');
jest.mock('../src/navigation/navigationRef', () => {
  const listeners: (() => void)[] = [];
  return {
    navigationRef: { isReady: jest.fn(), navigate: jest.fn(), getCurrentRoute: jest.fn() },
    onNavigationReady: (listener: () => void) => {
      listeners.push(listener);
      return () => undefined;
    },
    markNavigationReady: () => listeners.forEach(listener => listener()),
  };
});

const service = pushService as jest.Mocked<typeof pushService>;
const nav = navigationRef as unknown as { isReady: jest.Mock; navigate: jest.Mock; getCurrentRoute: jest.Mock };
const message: PushNotification = { kind: 'new_message', title: 'New message', body: 'Alice: hi', userId: 7, conversationId: 3 };
const chat = ['Chat', { id: '3', title: 'Conversation' }];

let appState: (state: AppStateStatus) => void;
let foreground: (push: PushNotification) => void;
let opened: (push: PushNotification) => void;

const app = () => (
  <PushNotificationsProvider>
    <Text>app</Text>
  </PushNotificationsProvider>
);

beforeEach(() => {
  jest.resetAllMocks();
  mockStatus = 'signedIn';
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_, listener) => {
    appState = listener;
    return { remove: jest.fn() };
  });
  nav.isReady.mockReturnValue(true);
  service.requestPermission.mockResolvedValue(true);
  service.hasPermission.mockResolvedValue(true);
  service.register.mockResolvedValue(undefined);
  service.initial.mockResolvedValue(null);
  service.watchToken.mockReturnValue(() => undefined);
  service.onForeground.mockImplementation(listener => {
    foreground = listener;
    return () => undefined;
  });
  service.onOpened.mockImplementation(listener => {
    opened = listener;
    return () => undefined;
  });
});

describe('PushNotificationsProvider', () => {
  it('registers the device once signed in and allowed', async () => {
    await render(app());
    await waitFor(() => expect(service.register).toHaveBeenCalled());
  });

  it('does not register when permission is refused or nobody is signed in', async () => {
    service.requestPermission.mockResolvedValue(false);
    const view = await render(app());
    await waitFor(() => expect(service.requestPermission).toHaveBeenCalled());
    mockStatus = 'signedOut';
    await view.rerender(app());
    expect(service.register).not.toHaveBeenCalled();
    expect(service.requestPermission).toHaveBeenCalledTimes(1);
  });

  it('tries again on return to the app until registration has worked once', async () => {
    service.register.mockRejectedValueOnce(new Error('offline'));
    await render(app());
    await waitFor(() => expect(service.register).toHaveBeenCalledTimes(1));
    await act(async () => appState('active'));
    expect(service.register).toHaveBeenCalledTimes(2);
    await act(async () => appState('active'));
    expect(service.register).toHaveBeenCalledTimes(2);
    expect(service.requestPermission).toHaveBeenCalledTimes(1);
  });

  it('never prompts again on return to the app after a refusal', async () => {
    service.requestPermission.mockResolvedValue(false);
    service.hasPermission.mockResolvedValue(false);
    await render(app());
    await act(async () => appState('active'));
    expect(service.requestPermission).toHaveBeenCalledTimes(1);
    expect(service.register).not.toHaveBeenCalled();
  });

  it('opens the starting tap when navigation became ready before the provider listened', async () => {
    nav.isReady.mockReturnValueOnce(false);
    service.initial.mockResolvedValue(message);
    await render(app());
    await waitFor(() => expect(nav.navigate).toHaveBeenCalledWith(...chat));
  });

  it('opens the screen of a notification tapped in the background', async () => {
    await render(app());
    await act(async () => opened(message));
    expect(nav.navigate).toHaveBeenCalledWith(...chat);
  });

  it('holds the tap that started the app until the session and navigation are ready', async () => {
    mockStatus = 'loading';
    nav.isReady.mockReturnValue(false);
    service.initial.mockResolvedValue(message);
    const view = await render(app());
    await act(async () => markNavigationReady());
    expect(nav.navigate).not.toHaveBeenCalled();
    mockStatus = 'signedIn';
    await view.rerender(app());
    await waitFor(() => expect(nav.navigate).toHaveBeenCalledWith(...chat));
    expect(nav.navigate).toHaveBeenCalledTimes(1);
  });

  it("ignores another account's notification", async () => {
    await render(app());
    await act(async () => opened({ ...message, userId: 8 }));
    await act(async () => foreground({ ...message, userId: 8 }));
    expect(nav.navigate).not.toHaveBeenCalled();
    expect(screen.queryByText('New message')).toBeNull();
  });

  it('shows a banner for a foreground push, refreshes the badges, and opens it on tap', async () => {
    await render(app());
    await act(async () => foreground(message));
    expect(mockRefreshNotifications).toHaveBeenCalled();
    expect(mockRefreshMessages).toHaveBeenCalled();
    await fireEvent.press(screen.getByText('New message'));
    expect(nav.navigate).toHaveBeenCalledWith(...chat);
    expect(screen.queryByText('New message')).toBeNull();
  });

  it('shows no banner over the chat it is about', async () => {
    nav.getCurrentRoute.mockReturnValue({ name: 'Chat', params: { id: '3' } });
    await render(app());
    await act(async () => foreground(message));
    expect(screen.queryByText('New message')).toBeNull();
  });
});
