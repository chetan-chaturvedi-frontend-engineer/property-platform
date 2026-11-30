package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.common.exception.ApiException;
import com.propertypro.property_platform.conversation.dto.MessageResponse;
import com.propertypro.property_platform.conversation.dto.SendMessageRequest;
import com.propertypro.property_platform.conversation.service.ConversationService;
import com.propertypro.property_platform.security.CurrentActor;
import com.propertypro.property_platform.security.ratelimit.RateLimitExceededException;
import com.propertypro.property_platform.security.ratelimit.RateLimitProperties;
import com.propertypro.property_platform.security.ratelimit.RateLimiter;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real-time chat. Sending and marking read go through the same {@link ConversationService} methods as REST (same
 * ownership checks, permissions, rate limit and validation); the resulting events are pushed by
 * {@link ChatBroadcaster}. The token is checked at the handshake and again here, so an expired or revoked session
 * is closed with 4401 and the client reconnects with a fresh token.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ChatWebSocketHandler extends TextWebSocketHandler {

	static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4401, "token_expired");
	private static final int SEND_TIME_LIMIT_MS = 5_000;
	private static final int SEND_BUFFER_LIMIT_BYTES = 64 * 1024;

	private final ConversationService conversations;
	private final ChatSessionRegistry registry;
	private final ChatBroadcaster broadcaster;
	private final JwtDecoder jwtDecoder;
	private final RateLimiter rateLimiter;
	private final RateLimitProperties limits;
	private final Validator validator;
	private final JsonMapper json;

	@Override
	public void afterConnectionEstablished(WebSocketSession raw) {
		WebSocketSession session = decorated(raw);
		CurrentActor actor = actor(session);
		registry.add(actor.userId(), session);
		registry.send(session, json.writeValueAsString(new ChatFrames.Ready(conversations.unreadCount(actor).unread())));
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		registry.remove(actor(session).userId(), session);
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		log.debug("Chat socket transport error: {}", exception.getMessage());
		ChatSessionRegistry.close(session, CloseStatus.SERVER_ERROR);
	}

	@Override
	protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
		WebSocketSession session = registry.find(raw).orElse(raw);
		if (!stillValid(session)) {
			ChatSessionRegistry.close(session, TOKEN_EXPIRED);
			return;
		}
		CurrentActor actor = actor(session);
		ChatFrames.Inbound frame;
		try {
			frame = json.readValue(message.getPayload(), ChatFrames.Inbound.class);
		}
		catch (JacksonException ex) {
			reply(session, new ChatFrames.Error("invalid_payload", "Frame must be a JSON object.", null, null));
			return;
		}
		if (frame == null || frame.type() == null) {
			reply(session, new ChatFrames.Error("invalid_payload", "Frame needs a type.", null, null));
			return;
		}
		String clientId = frame.clientId() != null && frame.clientId().length() <= 64 ? frame.clientId() : null;
		try {
			switch (frame.type()) {
				case "ping" -> reply(session, new ChatFrames.Pong());
				case "send" -> send(session, actor, frame, clientId);
				case "read" -> read(actor, frame);
				default -> reply(session, new ChatFrames.Error("invalid_payload", "Unknown frame type.", clientId, null));
			}
		}
		catch (RateLimitExceededException ex) {
			reply(session, new ChatFrames.Error(ex.getCode(), ex.getMessage(), clientId, ex.getRetryAfter().toSeconds()));
		}
		catch (ApiException ex) {
			reply(session, new ChatFrames.Error(ex.getCode(), ex.getMessage(), clientId, null));
		}
		catch (RuntimeException ex) {
			log.error("Chat frame failed", ex);
			reply(session, new ChatFrames.Error("internal_error", "Something went wrong.", clientId, null));
		}
	}

	@Override
	protected void handleBinaryMessage(WebSocketSession session, org.springframework.web.socket.BinaryMessage message) {
		reply(session, new ChatFrames.Error("invalid_payload", "Binary frames are not supported.", null, null));
	}

	private void send(WebSocketSession session, CurrentActor actor, ChatFrames.Inbound frame, String clientId) {
		if (frame.conversationId() == null || frame.conversationId() < 1) {
			throw invalid("conversationId must be a positive number.");
		}
		SendMessageRequest request = new SendMessageRequest(frame.body());
		for (ConstraintViolation<SendMessageRequest> violation : validator.validate(request)) {
			throw invalid("body " + violation.getMessage() + ".");
		}
		rateLimiter.acquire("message:write:user:" + actor.userId(), limits.messageWriteUser());
		MessageResponse sent = conversations.send(actor, frame.conversationId(), request);
		reply(session, new ChatFrames.Ack(clientId, sent));
	}

	private void read(CurrentActor actor, ChatFrames.Inbound frame) {
		if (frame.conversationId() == null || frame.conversationId() < 1) {
			throw invalid("conversationId must be a positive number.");
		}
		rateLimiter.acquire("message:write:user:" + actor.userId(), limits.messageWriteUser());
		conversations.markRead(actor, frame.conversationId());
	}

	/** Closes sockets whose token expired or whose session was revoked, even if the client is silent. */
	@Scheduled(fixedDelayString = "PT30S")
	void closeInvalidSessions() {
		for (WebSocketSession session : registry.all()) {
			if (!stillValid(session)) {
				ChatSessionRegistry.close(session, TOKEN_EXPIRED);
			}
		}
	}

	private boolean stillValid(WebSocketSession session) {
		try {
			jwtDecoder.decode((String) session.getAttributes().get(ChatHandshakeInterceptor.TOKEN));
			return true;
		}
		catch (JwtException ex) {
			return false;
		}
	}

	private void reply(WebSocketSession session, Object frame) {
		registry.send(session, json.writeValueAsString(frame));
	}

	private static ApiException invalid(String message) {
		return new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "invalid_payload", message);
	}

	private static CurrentActor actor(WebSocketSession session) {
		return (CurrentActor) session.getAttributes().get(ChatHandshakeInterceptor.ACTOR);
	}

	private static WebSocketSession decorated(WebSocketSession raw) {
		return new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
	}

}
