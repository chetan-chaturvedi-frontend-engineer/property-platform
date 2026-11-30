import React, { createContext, useContext, useEffect, useMemo } from 'react';
import { usePolledCount } from '../../hooks/usePolledCount';
import { chatService } from '../../services/chatService';
import { useAuth } from '../auth/AuthProvider';
import { useChatSocket } from './ChatSocketProvider';

interface UnreadValue {
  unread: number;
  refresh: () => void;
}

const UnreadMessagesContext = createContext<UnreadValue | undefined>(undefined);

/**
 * Unread messages across all conversations, for the Chats tab badge. The chat socket pushes the total; polling stays
 * as the fallback (fast while the socket is down, a slow safety net while it is up).
 */
export function UnreadMessagesProvider({ children }: { children: React.ReactNode }) {
  const { status } = useAuth();
  const { client, connected } = useChatSocket();
  const { count, refresh, setCount } = usePolledCount(chatService.unreadCount, status === 'signedIn', connected ? 120_000 : 20_000);
  useEffect(
    () =>
      client.subscribe(event => {
        if (event.type === 'ready' || event.type === 'unread') {
          setCount(event.unread);
        }
      }),
    [client, setCount],
  );
  const value = useMemo(() => ({ unread: count, refresh }), [count, refresh]);
  return <UnreadMessagesContext.Provider value={value}>{children}</UnreadMessagesContext.Provider>;
}

export function useUnreadMessages(): UnreadValue {
  const context = useContext(UnreadMessagesContext);
  if (!context) {
    throw new Error('useUnreadMessages must be used inside <UnreadMessagesProvider>');
  }
  return context;
}
