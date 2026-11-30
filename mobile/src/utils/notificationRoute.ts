import type { RootStackParamList } from '../navigation/types';
import type { NotificationLink, PushNotification } from '../types';

type Target<Name extends keyof RootStackParamList> = { screen: Name; params: RootStackParamList[Name] };

export type NotificationTarget =
  | Target<'Chat'>
  | Target<'Bookings'>
  | Target<'SellerPropertyDetails'>
  | Target<'SellerTabs'>
  | Target<'Notifications'>;

const list: NotificationTarget = { screen: 'Notifications', params: undefined };

/** The screen a notification opens; the notification list when there is no better one. */
export function routeForNotification(link: NotificationLink): NotificationTarget {
  const property: NotificationTarget =
    link.propertyId === undefined ? list : { screen: 'SellerPropertyDetails', params: { id: String(link.propertyId) } };
  switch (link.kind) {
    case 'new_message':
      return link.conversationId === undefined
        ? list
        : { screen: 'Chat', params: { id: String(link.conversationId), title: 'Conversation' } };
    case 'site_visit_booked':
    case 'site_visit_updated':
      // Bookings shows the user's own visits only; a builder sees theirs on the property; an assignee has no screen yet.
      if (link.relation === 'builder') {
        return property;
      }
      return link.relation === 'assignee' ? list : { screen: 'Bookings', params: undefined };
    case 'property_status_changed':
      return property;
    case 'subscription_updated':
      return { screen: 'SellerTabs', params: { screen: 'Account' } };
    case 'lead_assigned':
      return { screen: 'SellerTabs', params: { screen: 'Leads' } };
    default:
      return list;
  }
}

export interface Session {
  status: 'loading' | 'signedOut' | 'signedIn';
  userId?: number;
}

/** What to do with a tapped push: keep it while the session is being restored, ignore it if it is for nobody here. */
export function resolveTap(push: PushNotification, session: Session): 'wait' | 'ignore' | NotificationTarget {
  if (session.status === 'loading') {
    return 'wait';
  }
  if (session.status === 'signedOut' || (push.userId !== undefined && push.userId !== session.userId)) {
    return 'ignore';
  }
  return routeForNotification(push);
}
