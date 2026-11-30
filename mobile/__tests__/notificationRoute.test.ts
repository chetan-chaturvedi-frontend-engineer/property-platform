import { toPush } from '../src/services/mappers/pushMapper';
import { PushNotification } from '../src/types';
import { resolveTap, routeForNotification } from '../src/utils/notificationRoute';

describe('routeForNotification', () => {
  it.each([
    [{ kind: 'new_message', conversationId: 3 }, { screen: 'Chat', params: { id: '3', title: 'Conversation' } }],
    [{ kind: 'property_status_changed', propertyId: 25 }, { screen: 'SellerPropertyDetails', params: { id: '25' } }],
    [{ kind: 'site_visit_booked', relation: 'visitor' as const, propertyId: 25 }, { screen: 'Bookings' }],
    // Notifications stored before the server sent a relation.
    [{ kind: 'site_visit_booked', propertyId: 25 }, { screen: 'Bookings' }],
    [{ kind: 'site_visit_updated', relation: 'builder' as const, propertyId: 25 }, { screen: 'SellerPropertyDetails', params: { id: '25' } }],
    [{ kind: 'site_visit_updated', relation: 'assignee' as const, propertyId: 25 }, { screen: 'Notifications' }],
    [{ kind: 'subscription_updated' }, { screen: 'SellerTabs', params: { screen: 'Account' } }],
    [{ kind: 'lead_assigned' }, { screen: 'SellerTabs', params: { screen: 'Leads' } }],
    [{ kind: 'builder_team_updated' }, { screen: 'Notifications' }],
    [{ kind: 'something_newer' }, { screen: 'Notifications' }],
    [{ kind: 'new_message' }, { screen: 'Notifications' }],
    [{ kind: 'property_status_changed' }, { screen: 'Notifications' }],
  ])('routes %j', (link, expected) => {
    expect(routeForNotification(link)).toEqual(expected);
  });
});

describe('resolveTap', () => {
  const push: PushNotification = { kind: 'lead_assigned', title: 't', body: 'b', userId: 7 };

  it('waits while the session is being restored', () => {
    expect(resolveTap(push, { status: 'loading' })).toBe('wait');
  });

  it('ignores taps when signed out or signed in as someone else', () => {
    expect(resolveTap(push, { status: 'signedOut' })).toBe('ignore');
    expect(resolveTap(push, { status: 'signedIn', userId: 8 })).toBe('ignore');
  });

  it('routes the recipient', () => {
    expect(resolveTap(push, { status: 'signedIn', userId: 7 })).toEqual({ screen: 'SellerTabs', params: { screen: 'Leads' } });
  });
});

describe('toPush', () => {
  it('reads the string data the server sends', () => {
    expect(
      toPush({
        notification: { title: 'Site visit confirmed', body: 'b' },
        data: { type: 'site_visit_updated', notificationId: '42', userId: '7', propertyId: '25', visitId: '9', relation: 'visitor' },
      }),
    ).toEqual({ kind: 'site_visit_updated', title: 'Site visit confirmed', body: 'b', notificationId: 42, userId: 7, propertyId: 25, conversationId: undefined, relation: 'visitor' });
  });

  it('ignores other messages and unusable values', () => {
    expect(toPush(null)).toBeNull();
    expect(toPush({ notification: { title: 'Marketing' } })).toBeNull();
    expect(toPush({ data: { type: 'new_message', conversationId: 'abc', relation: 'owner' } })).toMatchObject({ conversationId: undefined, relation: undefined, title: '' });
  });
});
