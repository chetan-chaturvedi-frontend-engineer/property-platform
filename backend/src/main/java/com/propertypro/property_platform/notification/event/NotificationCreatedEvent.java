package com.propertypro.property_platform.notification.event;

import com.propertypro.property_platform.notification.domain.NotificationType;

import java.util.Map;

/**
 * Published inside the transaction that stores a notification and delivered after commit, so it can also be pushed
 * to the user's devices.
 */
public record NotificationCreatedEvent(Long notificationId, Long userId, NotificationType type, String title,
		String body, Map<String, Object> data) {

	/** The title and body can quote a private message. */
	@Override
	public String toString() {
		return "NotificationCreatedEvent[notificationId=" + notificationId + ", userId=" + userId + ", type=" + type
				+ "]";
	}

}
