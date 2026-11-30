import { useFocusEffect } from '@react-navigation/native';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState } from 'react-native';
import { useAsync } from '../../../hooks/useAsync';
import { ApiError } from '../../../services/api/apiClient';
import { chatService } from '../../../services/chatService';
import { toMessage } from '../../../services/mappers/chatMapper';
import { SocketRejectedError, SocketUnavailableError } from '../../../services/realtime/chatSocket';
import { ChatMessage } from '../../../types';
import { useAuth } from '../../auth/AuthProvider';
import { useChatSocket } from '../ChatSocketProvider';
import { useUnreadMessages } from '../UnreadMessagesProvider';

const POLL_MS = 4000;

/** The inbox; reloads when the tab comes into focus and whenever the socket reports a new message or a read. */
export function useChatThreads() {
  const { status } = useAuth();
  const { client } = useChatSocket();
  const signedIn = status === 'signedIn';
  const result = useAsync(() => (signedIn ? chatService.threads() : Promise.resolve([])), [signedIn]);
  const { reload } = result;
  useFocusEffect(
    useCallback(() => {
      reload();
    }, [reload]),
  );
  useEffect(
    () =>
      client.subscribe(event => {
        if (event.type === 'message' || event.type === 'read' || event.type === 'ready') {
          reload();
        }
      }),
    [client, reload],
  );
  return result;
}

interface ChatTarget {
  /** An existing conversation. */
  conversationId?: string;
  /** "Enquire now" about a property: the conversation is found, or created by the first message. */
  propertyId?: number;
}

/**
 * One conversation: loads the messages, receives new ones live over the chat socket (polling while it is down),
 * marks them read, and sends over the socket (REST when it is down). Without a conversation id
 * it first looks for the caller's existing conversation about the property; the first message creates it otherwise.
 */
export function useChatMessages({ conversationId, propertyId }: ChatTarget) {
  const { refresh: refreshUnread } = useUnreadMessages();
  const { client, connected } = useChatSocket();
  const [id, setId] = useState(conversationId);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [ready, setReady] = useState(false);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string>();
  const lastId = useRef(0);

  const append = useCallback((incoming: ChatMessage[]) => {
    const fresh = incoming.filter(m => m.id > lastId.current);
    if (fresh.length === 0) {
      return false;
    }
    lastId.current = fresh[fresh.length - 1].id;
    setMessages(current => [...current, ...fresh]);
    return true;
  }, []);

  /** A conversation with messages that arrived while the app was off screen. */
  const unseen = useRef<string>(undefined);

  const sendRead = useCallback(
    (conversation: string) => {
      // The socket's unread frame updates the badge; REST needs an explicit refresh.
      if (!client.send({ type: 'read', conversationId: Number(conversation) })) {
        chatService.markRead(conversation).then(refreshUnread).catch(() => undefined);
      }
    },
    [client, refreshUnread],
  );

  // Only what the user can see counts as read: the socket can keep delivering while the app is in the background.
  const markRead = useCallback(
    (conversation: string) => {
      if (AppState.currentState === 'background' || AppState.currentState === 'inactive') {
        unseen.current = conversation;
      } else {
        sendRead(conversation);
      }
    },
    [sendRead],
  );

  useEffect(() => {
    const subscription = AppState.addEventListener('change', state => {
      if (state === 'active' && id !== undefined && unseen.current === id) {
        unseen.current = undefined;
        sendRead(id);
      }
    });
    return () => subscription.remove();
  }, [id, sendRead]);

  // Find the existing conversation for an "Enquire now" about a property.
  useEffect(() => {
    if (id !== undefined || propertyId === undefined) {
      setReady(id !== undefined ? false : true);
      return undefined;
    }
    let active = true;
    chatService
      .threads()
      .then(threads => {
        const existing = threads.find(t => t.propertyId === propertyId && t.role === 'buyer');
        if (active && existing) {
          setId(existing.id);
        } else if (active) {
          setReady(true);
        }
      })
      .catch(() => active && setReady(true));
    return () => {
      active = false;
    };
  }, [id, propertyId]);

  // Load the history when the conversation is known.
  useEffect(() => {
    if (id === undefined) {
      return undefined;
    }
    let active = true;
    lastId.current = 0;
    setMessages([]);
    chatService
      .messages(id)
      .then(loaded => {
        if (!active) {
          return;
        }
        append(loaded);
        setReady(true);
        markRead(id);
      })
      .catch(e => {
        if (active) {
          setError(e instanceof ApiError ? e.message : 'Could not load the conversation.');
          setReady(true);
        }
      });
    return () => {
      active = false;
    };
  }, [id, append, markRead]);

  // REST catch-up: once on every (re)connect for what was missed, and every few seconds while the socket is down.
  useEffect(() => {
    if (id === undefined) {
      return undefined;
    }
    let active = true;
    const catchUp = () => {
      if (lastId.current === 0) {
        return; // history still loading
      }
      chatService
        .messages(id, lastId.current)
        .then(newer => {
          if (active && append(newer) && newer.some(m => !m.fromMe)) {
            markRead(id);
          }
        })
        .catch(() => undefined);
    };
    if (connected) {
      catchUp();
      return () => {
        active = false;
      };
    }
    const timer = setInterval(catchUp, POLL_MS);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, [id, connected, append, markRead]);

  // Live messages.
  useEffect(() => {
    if (id === undefined) {
      return undefined;
    }
    return client.subscribe(event => {
      if (event.type === 'message' && String(event.message.conversationId) === id) {
        const message = toMessage(event.message);
        if (append([message]) && !message.fromMe) {
          markRead(id);
        }
      }
    });
  }, [id, client, append, markRead]);

  async function send(text: string): Promise<boolean> {
    const body = text.trim();
    if (!body || sending) {
      return false;
    }
    setSending(true);
    setError(undefined);
    try {
      if (id === undefined && propertyId !== undefined) {
        const thread = await chatService.start(propertyId, body);
        setId(thread.id);
      } else if (id !== undefined) {
        append([await sendMessage(id, body)]);
      }
      return true;
    } catch (e) {
      setError(e instanceof ApiError || e instanceof SocketRejectedError ? e.message : 'Could not send. Check your connection.');
      return false;
    } finally {
      setSending(false);
    }
  }

  /** Over the socket when it is up; REST when it is down or did not answer in time. */
  async function sendMessage(conversation: string, body: string): Promise<ChatMessage> {
    try {
      return toMessage(await client.sendMessage(Number(conversation), body));
    } catch (e) {
      if (!(e instanceof SocketUnavailableError)) {
        throw e;
      }
      return chatService.send(conversation, body);
    }
  }

  return { messages, ready, sending, error, send };
}
