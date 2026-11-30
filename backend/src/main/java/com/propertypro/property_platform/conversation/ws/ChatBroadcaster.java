package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.conversation.dto.MessageResponse;
import com.propertypro.property_platform.conversation.event.ConversationReadEvent;
import com.propertypro.property_platform.conversation.event.MessageCreatedEvent;
import com.propertypro.property_platform.conversation.service.ConversationService;
import com.propertypro.property_platform.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;

/**
 * Pushes committed chat changes to the participants' open sockets, whether the change came from REST or from a
 * socket. Failures are swallowed: the client's REST fallback always has the truth.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ChatBroadcaster {

	private final ChatSessionRegistry registry;
	private final ConversationService conversations;
	private final JsonMapper json;

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onMessage(MessageCreatedEvent event) {
		safely(() -> {
			for (Long userId : new Long[] { event.senderId(), event.recipientId() }) {
				Collection<WebSocketSession> sessions = registry.sessionsOf(userId);
				if (sessions.isEmpty()) {
					continue;
				}
				MessageResponse message = new MessageResponse(event.messageId(), event.conversationId(),
						userId.equals(event.senderId()), event.body(), event.createdAt());
				String frame = json.writeValueAsString(new ChatFrames.Message(message));
				sessions.forEach(session -> registry.send(session, frame));
				pushUnread(userId);
			}
		});
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onRead(ConversationReadEvent event) {
		safely(() -> {
			String byMe = json.writeValueAsString(new ChatFrames.Read(event.conversationId(), true));
			registry.sessionsOf(event.readerId()).forEach(session -> registry.send(session, byMe));
			String byOther = json.writeValueAsString(new ChatFrames.Read(event.conversationId(), false));
			registry.sessionsOf(event.otherId()).forEach(session -> registry.send(session, byOther));
			pushUnread(event.readerId());
		});
	}

	/** The badge total, computed once with the permissions of the user's first open socket. */
	private void pushUnread(Long userId) {
		Collection<WebSocketSession> sessions = registry.sessionsOf(userId);
		if (sessions.isEmpty()) {
			return;
		}
		CurrentActor actor = (CurrentActor) sessions.iterator().next().getAttributes()
			.get(ChatHandshakeInterceptor.ACTOR);
		String frame = json.writeValueAsString(new ChatFrames.Unread(conversations.unreadCount(actor).unread()));
		sessions.forEach(session -> registry.send(session, frame));
	}

	private static void safely(Runnable action) {
		try {
			action.run();
		}
		catch (RuntimeException ex) {
			log.warn("Chat push failed: {}", ex.getMessage());
		}
	}

}
