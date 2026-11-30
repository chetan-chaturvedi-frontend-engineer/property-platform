package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.security.CorsProperties;
import jakarta.websocket.server.ServerContainer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.context.ServletContextAware;

/** The chat socket lives under {@code /api} so the reverse proxy needs no extra route. */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
class ChatWebSocketConfig implements WebSocketConfigurer {

	static final String PATH = "/api/v1/ws/chat";
	/** A message body is at most 2000 characters; with JSON escaping a frame stays well below this. */
	static final int MAX_FRAME_BYTES = 16 * 1024;

	private final ChatWebSocketHandler handler;
	private final ChatHandshakeInterceptor interceptor;
	private final CorsProperties cors;

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		// The app sends no Origin header; browsers (if ever) must come from an allowed origin.
		registry.addHandler(handler, PATH)
			.addInterceptors(interceptor)
			.setAllowedOrigins(cors.allowedOrigins().toArray(String[]::new));
	}

	/**
	 * Larger frames are refused by the container, which closes the socket (1009). MockMvc tests have no real
	 * container (no ServerContainer attribute), so the limits are applied only when there is one.
	 */
	@Bean
	ServletContextAware chatContainerLimits() {
		return servletContext -> {
			Object container = servletContext.getAttribute("jakarta.websocket.server.ServerContainer");
			if (container instanceof ServerContainer server) {
				server.setDefaultMaxTextMessageBufferSize(MAX_FRAME_BYTES);
				server.setDefaultMaxBinaryMessageBufferSize(1024);
			}
		};
	}

}
