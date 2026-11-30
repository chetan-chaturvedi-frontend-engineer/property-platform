import type { PushNotification, VisitRelation } from '../../types';

/** The parts of a Firebase remote message the app reads. Every data value arrives as a string. */
export interface RemotePush {
  notification?: { title?: string; body?: string };
  data?: { [key: string]: unknown };
}

const RELATIONS: readonly string[] = ['visitor', 'builder', 'assignee'];

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value ? value : undefined;
}

function id(value: unknown): number | undefined {
  const parsed = Number(text(value));
  return Number.isInteger(parsed) && parsed > 0 ? parsed : undefined;
}

/** Null for messages that are not one of the backend's notifications. */
export function toPush(message: RemotePush | null | undefined): PushNotification | null {
  const data = message?.data;
  const kind = text(data?.type);
  if (!message || !data || !kind) {
    return null;
  }
  const relation = text(data.relation);
  return {
    kind,
    title: message.notification?.title ?? '',
    body: message.notification?.body ?? '',
    userId: id(data.userId),
    notificationId: id(data.notificationId),
    propertyId: id(data.propertyId),
    conversationId: id(data.conversationId),
    relation: relation && RELATIONS.includes(relation) ? (relation as VisitRelation) : undefined,
  };
}
