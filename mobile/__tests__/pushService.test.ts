import { getApps } from '@react-native-firebase/app';
import { deleteToken, getToken, onTokenRefresh } from '@react-native-firebase/messaging';
import { Platform } from 'react-native';
import { apiClient } from '../src/services/api/apiClient';
import { authService } from '../src/services/authService';
import { pushService } from '../src/services/pushService';

jest.mock('../src/services/api/apiClient', () => ({
  ...jest.requireActual('../src/services/api/apiClient'),
  apiClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

const api = apiClient as jest.Mocked<typeof apiClient>;
const apps = getApps as jest.Mock;
const token = getToken as jest.Mock;
const remove = deleteToken as jest.Mock;
const platform = Platform.OS === 'ios' ? 'ios' : 'android';

beforeEach(() => {
  jest.clearAllMocks();
  apps.mockReturnValue([{}]);
  token.mockResolvedValue('fcm-1');
  remove.mockResolvedValue(undefined);
  api.post.mockResolvedValue(undefined);
});

describe('device registration', () => {
  it('registers the token for this platform', async () => {
    await pushService.register();
    expect(api.post).toHaveBeenCalledWith('/device-tokens', { token: 'fcm-1', platform });
  });

  it('registers a rotated token', async () => {
    pushService.watchToken();
    (onTokenRefresh as jest.Mock).mock.calls[0][1]('fcm-2');
    expect(api.post).toHaveBeenCalledWith('/device-tokens', { token: 'fcm-2', platform });
  });

  it('removes the device before logging out', async () => {
    await pushService.register();
    api.post.mockClear();
    await authService.signOut();
    expect(api.post.mock.calls.map(call => call[0])).toEqual(['/device-tokens/unregister', '/auth/logout']);
    expect(api.post).toHaveBeenCalledWith('/device-tokens/unregister', { token: 'fcm-1' });
    expect(remove).toHaveBeenCalled();
  });

  it('still signs out when removal fails', async () => {
    await pushService.register();
    api.post.mockRejectedValue(new Error('offline'));
    remove.mockRejectedValue(new Error('offline'));
    await expect(authService.signOut()).resolves.toBeUndefined();
  });

  it('does not wait forever for Firebase on sign-out', async () => {
    jest.useFakeTimers();
    remove.mockReturnValue(new Promise(() => undefined));
    const done = pushService.unregister();
    await jest.advanceTimersByTimeAsync(3000);
    await expect(done).resolves.toBeUndefined();
    jest.useRealTimers();
  });

  it('does nothing in a build without Firebase config', async () => {
    apps.mockReturnValue([]);
    await expect(pushService.requestPermission()).resolves.toBe(false);
    await pushService.register();
    await pushService.unregister();
    await expect(pushService.initial()).resolves.toBeNull();
    pushService.watchToken()();
    pushService.onForeground(jest.fn())();
    pushService.registerBackgroundHandler();
    expect(api.post).not.toHaveBeenCalled();
    expect(token).not.toHaveBeenCalled();
  });
});
