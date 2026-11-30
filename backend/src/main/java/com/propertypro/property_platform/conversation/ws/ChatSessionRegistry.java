package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.security.CurrentActor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Open chat sockets by user. A user may have a few (several devices); the oldest is closed beyond the cap. */
@Slf4j
@Component
public class ChatSessionRegistry {

	static final int MAX_SESSIONS_PER_USER = 5;

	private final Map<Long, List<WebSocketSession>> byUser = new ConcurrentHashMap<>();

	void add(Long userId, WebSocketSession session) {
		List<WebSocketSession> sessions = byUser.computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>());
		sessions.add(session);
		while (sessions.size() > MAX_SESSIONS_PER_USER) {
			WebSocketSession oldest = sessions.remove(0);
			close(oldest, new CloseStatus(4408, "too_many_connections"));
		}
	}

	void remove(Long userId, WebSocketSession session) {
		byUser.computeIfPresent(userId, (id, sessions) -> {
			sessions.removeIf(s -> s.getId().equals(session.getId()));
			return sessions.isEmpty() ? null : sessions;
		});
	}

	Collection<WebSocketSession> sessionsOf(Long userId) {
		return byUser.getOrDefault(userId, List.of());
	}

	Optional<WebSocketSession> find(WebSocketSession raw) {
		Object actor = raw.getAttributes().get(ChatHandshakeInterceptor.ACTOR);
		if (!(actor instanceof CurrentActor current)) {
			return Optional.empty();
		}
		return sessionsOf(current.userId()).stream().filter(s -> s.getId().equals(raw.getId())).findFirst();
	}

	List<WebSocketSession> all() {
		List<WebSocketSession> all = new ArrayList<>();
		byUser.values().forEach(all::addAll);
		return all;
	}

	void send(WebSocketSession session, String json) {
		try {
			if (session.isOpen()) {
				session.sendMessage(new TextMessage(json));
			}
		}
		catch (IOException | RuntimeException ex) {
			// A slow or broken socket must not affect others; the client reconnects and refetches over REST.
			log.debug("Dropping chat socket {}: {}", session.getId(), ex.getMessage());
			close(session, CloseStatus.SESSION_NOT_RELIABLE);
		}
	}

	static void close(WebSocketSession session, CloseStatus status) {
		try {
			session.close(status);
		}
		catch (IOException | RuntimeException ex) {
			log.debug("Chat socket already closed: {}", ex.getMessage());
		}
	}

}
