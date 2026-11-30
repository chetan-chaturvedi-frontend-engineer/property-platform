package com.propertypro.property_platform.conversation.event;

import java.time.Instant;

/** Published inside the transaction of every message sent (REST or WebSocket); delivered live after commit. */
public record MessageCreatedEvent(Long conversationId, Long messageId, Long senderId, Long recipientId, String body,
		Instant createdAt) {
}
