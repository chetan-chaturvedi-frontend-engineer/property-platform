package com.propertypro.property_platform.conversation.event;

/** Published when {@code readerId} marked a conversation read; {@code otherId} is the other participant. */
public record ConversationReadEvent(Long conversationId, Long readerId, Long otherId) {
}
