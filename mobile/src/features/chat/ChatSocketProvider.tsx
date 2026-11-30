import React, { createContext, useContext, useEffect, useMemo, useState } from 'react';
import { AppState } from 'react-native';
import { env } from '../../config/env';
import { getAccessToken, refreshAccessToken } from '../../services/api/tokenManager';
import { ChatSocketClient, ChatSocketStatus, SocketLike } from '../../services/realtime/chatSocket';
import { chatSocketUrl, tokenExpiryMs } from '../../utils/socketUrl';
import { useAuth } from '../auth/AuthProvider';

interface ChatSocketValue {
  client: ChatSocketClient;
  connected: boolean;
}

const ChatSocketContext = createContext<ChatSocketValue | undefined>(undefined);

/** React Native's WebSocket takes the upgrade headers as a third argument (not part of the web API). */
function createSocket(url: string, headers: Record<string, string>): SocketLike {
  const NativeSocket = WebSocket as unknown as new (u: string, p: null, o: { headers: Record<string, string> }) => SocketLike;
  return new NativeSocket(url, null, { headers });
}

/** One chat socket for the signed-in user, shared by the inbox, threads and the unread badge. */
export function ChatSocketProvider({ children }: { children: React.ReactNode }) {
  const { status } = useAuth();
  const [state, setState] = useState<ChatSocketStatus>('idle');
  const client = useMemo(
    () =>
      new ChatSocketClient({
        url: chatSocketUrl(env.apiBaseUrl),
        createSocket,
        getToken: getAccessToken,
        refreshToken: refreshAccessToken,
        tokenExpiryMs,
      }),
    [],
  );

  useEffect(() => {
    const unsubscribe = client.onStatus(setState);
    return unsubscribe;
  }, [client]);

  useEffect(() => {
    if (status !== 'signedIn') {
      client.stop();
      return undefined;
    }
    client.start();
    const subscription = AppState.addEventListener('change', next => next === 'active' && client.reconnectNow());
    return () => {
      subscription.remove();
      client.stop();
    };
  }, [client, status]);

  const value = useMemo(() => ({ client, connected: state === 'open' }), [client, state]);
  return <ChatSocketContext.Provider value={value}>{children}</ChatSocketContext.Provider>;
}

export function useChatSocket(): ChatSocketValue {
  const context = useContext(ChatSocketContext);
  if (!context) {
    throw new Error('useChatSocket must be used inside <ChatSocketProvider>');
  }
  return context;
}
