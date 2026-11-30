import { act, renderHook, waitFor } from '@testing-library/react-native';
import { AppState, AppStateStatus } from 'react-native';
import { useChatMessages } from '../src/features/chat/hooks/useChat';
import { chatService } from '../src/services/chatService';

const mockSend = jest.fn((_frame: unknown) => true);
let mockEvent: (event: unknown) => void;
const mockClient = {
  send: mockSend,
  subscribe: (listener: (event: unknown) => void) => {
    mockEvent = listener;
    return () => undefined;
  },
};
jest.mock('../src/features/chat/ChatSocketProvider', () => ({ useChatSocket: () => ({ client: mockClient, connected: true }) }));
// Stable, as in the real provider: the hook's effects depend on it.
const mockUnread = { refresh: jest.fn() };
jest.mock('../src/features/chat/UnreadMessagesProvider', () => ({ useUnreadMessages: () => mockUnread }));
jest.mock('../src/features/auth/AuthProvider', () => ({ useAuth: () => ({ status: 'signedIn' }) }));
jest.mock('../src/services/chatService');

const service = chatService as jest.Mocked<typeof chatService>;
const read = { type: 'read', conversationId: 3 };
const incoming = (id: number) => ({
  type: 'message',
  message: { id, conversationId: 3, body: 'hi', fromMe: false, createdAt: '2026-12-01T10:00:00Z' },
});

let appStateListeners: ((state: AppStateStatus) => void)[] = [];

function moveApp(state: AppStateStatus) {
  AppState.currentState = state;
  appStateListeners.forEach(listener => listener(state));
}

beforeEach(() => {
  jest.clearAllMocks();
  appStateListeners = [];
  AppState.currentState = 'active';
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_, listener) => {
    appStateListeners.push(listener);
    return { remove: () => (appStateListeners = appStateListeners.filter(l => l !== listener)) };
  });
  service.messages.mockResolvedValue([]);
});

describe('read receipts of an open chat', () => {
  it('marks a message read while the app is on screen', async () => {
    const { result } = await renderHook(() => useChatMessages({ conversationId: '3' }));
    await waitFor(() => expect(result.current.ready).toBe(true));
    mockSend.mockClear();
    await act(async () => mockEvent(incoming(10)));
    expect(mockSend).toHaveBeenCalledWith(read);
  });

  it('waits until the user returns for a message that arrives in the background', async () => {
    const { result } = await renderHook(() => useChatMessages({ conversationId: '3' }));
    await waitFor(() => expect(result.current.ready).toBe(true));
    mockSend.mockClear();
    await act(async () => moveApp('background'));
    await act(async () => mockEvent(incoming(10)));
    expect(result.current.messages).toHaveLength(1);
    expect(mockSend).not.toHaveBeenCalled();
    await act(async () => moveApp('active'));
    expect(mockSend).toHaveBeenCalledTimes(1);
    expect(mockSend).toHaveBeenCalledWith(read);
  });

  it('sends nothing on return when nothing arrived', async () => {
    const { result } = await renderHook(() => useChatMessages({ conversationId: '3' }));
    await waitFor(() => expect(result.current.ready).toBe(true));
    mockSend.mockClear();
    await act(async () => moveApp('background'));
    await act(async () => moveApp('active'));
    expect(mockSend).not.toHaveBeenCalled();
  });
});
