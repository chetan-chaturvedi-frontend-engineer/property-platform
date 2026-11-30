package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.security.CurrentActor;
import com.propertypro.property_platform.security.Permissions;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * Runs after the security filter chain has validated the bearer token of the upgrade request (a missing, expired or
 * revoked token never gets here: 401). Keeps the caller and token on the socket for the later frames.
 */
@Component
class ChatHandshakeInterceptor implements HandshakeInterceptor {

	static final String ACTOR = "actor";
	static final String TOKEN = "token";

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
			Map<String, Object> attributes) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
			response.setStatusCode(HttpStatus.UNAUTHORIZED);
			return false;
		}
		CurrentActor actor = CurrentActor.from(authentication);
		if (!actor.has(Permissions.CONVERSATION_LIST) || !actor.has(Permissions.MESSAGE_LIST)) {
			response.setStatusCode(HttpStatus.FORBIDDEN);
			return false;
		}
		attributes.put(ACTOR, actor);
		attributes.put(TOKEN, jwt.getTokenValue());
		return true;
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
			Exception exception) {
	}

}
