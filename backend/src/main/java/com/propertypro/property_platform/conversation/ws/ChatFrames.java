package com.propertypro.property_platform.conversation.ws;

import com.propertypro.property_platform.conversation.dto.MessageResponse;

/** JSON text frames of the chat socket, see docs/api/conversations-websocket.md. */
public final class ChatFrames {

	private ChatFrames() {
	}

	/** Client to server. {@code type}: send, read or ping. */
	public record Inbound(String type, Long conversationId, String body, String clientId) {
	}

	/** Server to client: the socket is open and authorised; {@code unread} is the caller's total. */
	public record Ready(String type, long unread) {
		public Ready(long unread) {
			this("ready", unread);
		}
	}

	/** Server to client: a new message in one of the caller's conversations ({@code mine} is the caller's view). */
	public record Message(String type, MessageResponse message) {
		public Message(MessageResponse message) {
			this("message", message);
		}
	}

	/** Server to client: answer to the {@code send} that carried this {@code clientId}. */
	public record Ack(String type, String clientId, MessageResponse message) {
		public Ack(String clientId, MessageResponse message) {
			this("ack", clientId, message);
		}
	}

	/** Server to client: {@code byMe} true when the caller read it (other devices), false when the other party did. */
	public record Read(String type, Long conversationId, boolean byMe) {
		public Read(Long conversationId, boolean byMe) {
			this("read", conversationId, byMe);
		}
	}

	/** Server to client: the caller's new total of unread messages, for the badge. */
	public record Unread(String type, long unread) {
		public Unread(long unread) {
			this("unread", unread);
		}
	}

	public record Error(String type, String code, String message, String clientId, Long retryAfterSeconds) {
		public Error(String code, String message, String clientId, Long retryAfterSeconds) {
			this("error", code, message, clientId, retryAfterSeconds);
		}
	}

	public record Pong(String type) {
		public Pong() {
			this("pong");
		}
	}

}
