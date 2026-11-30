package com.propertypro.property_platform.conversation;

import com.propertypro.property_platform.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The chat socket (docs/api/conversations-websocket.md) against the real server, through real logins. It needs its
 * own context (a real port); that context is closed afterwards so its background jobs stop touching the shared
 * test database while other classes run.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatWebSocketTests extends AbstractIntegrationTest {

	@LocalServerPort
	private int port;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JsonMapper json;

	private final List<Client> clients = new ArrayList<>();
	private long ownerId;
	private String owner;
	private String alice;
	private String carol;
	private long conversationId;

	@BeforeEach
	void setUp() throws Exception {
		ownerId = account("owner@example.com", "Olivia Owner");
		account("alice@example.com", "Alice Buyer");
		account("carol@example.com", "Carol Other");
		owner = signIn("owner@example.com");
		alice = signIn("alice@example.com");
		carol = signIn("carol@example.com");
		long property = jdbc.queryForObject("""
				INSERT INTO property_projects (user_id, slug, property_type, project_name, builder_company_name,
					project_email, project_phone, city, publication_status, published_at)
				VALUES (?, 'green-acres', 'apartment', 'Green Acres', 'Builder', 'sales@example.com',
					'+919999999999', 'Pune', 'published', now()) RETURNING id""", Long.class, ownerId);
		var created = mvc.perform(post("/api/v1/conversations").header(HttpHeaders.AUTHORIZATION, "Bearer " + alice)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"propertyId\":%d,\"message\":\"Is it available?\"}".formatted(property)))
			.andExpect(status().isCreated()).andReturn();
		conversationId = Long.parseLong(json(created.getResponse().getContentAsString(), "$.id"));
	}

	@AfterEach
	void tearDown() {
		clients.forEach(c -> c.socket.abort());
		jdbc.execute("TRUNCATE system_logs, users RESTART IDENTITY CASCADE");
	}

	@Test
	void connectingWithoutOrWithABadTokenIsRefused() {
		assertThat(handshakeStatus(null)).isEqualTo(401);
		assertThat(handshakeStatus("not-a-token")).isEqualTo(401);
	}

	@Test
	void aRevokedSessionCannotConnect() {
		jdbc.update("UPDATE auth_sessions SET revoked_at = now()");
		assertThat(handshakeStatus(alice)).isEqualTo(401);
	}

	@Test
	void readyCarriesTheUnreadTotal() throws Exception {
		Client ownerSocket = connect(owner);
		assertThat(ownerSocket.next("ready").path("unread").asLong()).isEqualTo(1);
	}

	@Test
	void aMessageSentOverTheSocketIsAcknowledgedAndPushedToBothSides() throws Exception {
		Client alice1 = connect(alice);
		Client alice2 = connect(alice);
		Client ownerSocket = connect(owner);
		for (Client c : List.of(alice1, alice2, ownerSocket)) {
			c.next("ready");
		}

		alice1.send("{\"type\":\"send\",\"conversationId\":%d,\"body\":\"  Can I visit Saturday? \",\"clientId\":\"c-1\"}"
			.formatted(conversationId));

		JsonNode ack = alice1.next("ack");
		assertThat(ack.path("clientId").asText()).isEqualTo("c-1");
		assertThat(ack.path("message").path("body").asText()).isEqualTo("Can I visit Saturday?");
		assertThat(ack.path("message").path("mine").asBoolean()).isTrue();
		long messageId = ack.path("message").path("id").asLong();

		JsonNode pushed = ownerSocket.next("message");
		assertThat(pushed.path("message").path("id").asLong()).isEqualTo(messageId);
		assertThat(pushed.path("message").path("mine").asBoolean()).isFalse();
		assertThat(ownerSocket.next("unread").path("unread").asLong()).isEqualTo(2);

		JsonNode mirrored = alice2.next("message");
		assertThat(mirrored.path("message").path("mine").asBoolean()).isTrue();

		// REST sees the same message: one service behind both.
		getWithToken("/api/v1/conversations/%d/messages?after=%d".formatted(conversationId, messageId - 1), owner)
			.andExpect(status().isOk());
	}

	@Test
	void aMessageSentOverRestIsPushedLive() throws Exception {
		Client alice1 = connect(alice);
		alice1.next("ready");
		mvc.perform(post("/api/v1/conversations/%d/messages".formatted(conversationId))
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner).contentType(MediaType.APPLICATION_JSON)
			.content("{\"body\":\"Yes, come by.\"}")).andExpect(status().isCreated());

		JsonNode pushed = alice1.next("message");
		assertThat(pushed.path("message").path("body").asText()).isEqualTo("Yes, come by.");
		assertThat(pushed.path("message").path("mine").asBoolean()).isFalse();
		assertThat(alice1.next("unread").path("unread").asLong()).isEqualTo(1);
	}

	@Test
	void markingReadTellsTheOtherPartyAndUpdatesTheBadge() throws Exception {
		Client ownerSocket = connect(owner);
		Client aliceSocket = connect(alice);
		ownerSocket.next("ready");
		aliceSocket.next("ready");

		ownerSocket.send("{\"type\":\"read\",\"conversationId\":%d}".formatted(conversationId));

		assertThat(ownerSocket.next("read").path("byMe").asBoolean()).isTrue();
		assertThat(ownerSocket.next("unread").path("unread").asLong()).isZero();
		JsonNode seenByOther = aliceSocket.next("read");
		assertThat(seenByOther.path("byMe").asBoolean()).isFalse();
		assertThat(seenByOther.path("conversationId").asLong()).isEqualTo(conversationId);
	}

	@Test
	void aStrangerCannotSendToOrReadSomeoneElsesConversation() throws Exception {
		Client carolSocket = connect(carol);
		Client ownerSocket = connect(owner);
		carolSocket.next("ready");
		ownerSocket.next("ready");

		carolSocket.send("{\"type\":\"send\",\"conversationId\":%d,\"body\":\"hello\",\"clientId\":\"x\"}"
			.formatted(conversationId));
		JsonNode error = carolSocket.next("error");
		assertThat(error.path("code").asText()).isEqualTo("conversation_not_found");
		assertThat(error.path("clientId").asText()).isEqualTo("x");

		carolSocket.send("{\"type\":\"read\",\"conversationId\":%d}".formatted(conversationId));
		assertThat(carolSocket.next("error").path("code").asText()).isEqualTo("conversation_not_found");
		assertThat(ownerSocket.pollQuietly()).isNull();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM messages", Integer.class)).isEqualTo(1);
	}

	@Test
	void invalidFramesGetAnErrorAndTheSocketStaysOpen() throws Exception {
		Client aliceSocket = connect(alice);
		aliceSocket.next("ready");
		List<String> bad = List.of("not json", "[]", "{}", "{\"type\":\"dance\"}",
				"{\"type\":\"send\",\"body\":\"hi\"}",
				"{\"type\":\"send\",\"conversationId\":0,\"body\":\"hi\"}",
				"{\"type\":\"send\",\"conversationId\":%d}".formatted(conversationId),
				"{\"type\":\"send\",\"conversationId\":%d,\"body\":\"   \"}".formatted(conversationId),
				"{\"type\":\"send\",\"conversationId\":%d,\"body\":\"%s\"}".formatted(conversationId, "x".repeat(2001)),
				"{\"type\":\"send\",\"conversationId\":\"abc\",\"body\":\"hi\"}");
		for (String frame : bad) {
			aliceSocket.send(frame);
			assertThat(aliceSocket.next("error").path("code").asText()).as(frame).isEqualTo("invalid_payload");
		}
		aliceSocket.send("{\"type\":\"ping\"}");
		aliceSocket.next("pong");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM messages", Integer.class)).isEqualTo(1);
	}

	@Test
	void anOversizedFrameClosesTheSocket() throws Exception {
		Client aliceSocket = connect(alice);
		aliceSocket.next("ready");
		aliceSocket.send("{\"type\":\"send\",\"conversationId\":1,\"body\":\"" + "x".repeat(40_000) + "\"}");
		assertThat(aliceSocket.awaitClose()).isEqualTo(1009);
	}

	@Test
	void sendingIsRateLimitedLikeRest() throws Exception {
		Client aliceSocket = connect(alice);
		aliceSocket.next("ready");
		boolean limited = false;
		for (int i = 0; i < 700 && !limited; i++) {
			aliceSocket.send("{\"type\":\"send\",\"conversationId\":%d,\"body\":\"m%d\"}".formatted(conversationId, i));
			JsonNode reply = aliceSocket.nextOf("ack", "error");
			if ("error".equals(reply.path("type").asText())) {
				assertThat(reply.path("code").asText()).isEqualTo("rate_limited");
				assertThat(reply.path("retryAfterSeconds").asLong()).isPositive();
				limited = true;
			}
		}
		assertThat(limited).isTrue();
	}

	@Test
	void aSessionRevokedWhileConnectedIsClosedWith4401() throws Exception {
		Client aliceSocket = connect(alice);
		aliceSocket.next("ready");
		jdbc.update("UPDATE auth_sessions SET revoked_at = now()");
		aliceSocket.send("{\"type\":\"ping\"}");
		assertThat(aliceSocket.awaitClose()).isEqualTo(4401);
	}

	private int handshakeStatus(String token) {
		try {
			connect(token);
			return 101;
		}
		catch (CompletionException ex) {
			if (ex.getCause() instanceof WebSocketHandshakeException handshake) {
				return handshake.getResponse().statusCode();
			}
			throw ex;
		}
	}

	private Client connect(String token) {
		Client client = new Client();
		WebSocket.Builder builder = HttpClient.newHttpClient().newWebSocketBuilder();
		if (token != null) {
			builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		}
		client.socket = builder.buildAsync(URI.create("ws://localhost:" + port + "/api/v1/ws/chat"), client.listener)
			.orTimeout(10, TimeUnit.SECONDS).join();
		clients.add(client);
		return client;
	}

	private long account(String email, String fullName) {
		return jdbc.queryForObject("""
				INSERT INTO users (email, password_hash, full_name, status, user_type, email_verified)
				VALUES (?, ?, ?, 'active', 'user', now()) RETURNING id""", Long.class, email,
				passwordEncoder.encode(PASSWORD), fullName);
	}

	private String signIn(String email) throws Exception {
		return accessToken(login(email, PASSWORD));
	}

	/** Collects text frames and the close code of one socket. */
	private final class Client {

		WebSocket socket;
		private final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
		private final CompletableFuture<Integer> closed = new CompletableFuture<>();
		private final StringBuilder partial = new StringBuilder();
		private final WebSocket.Listener listener = new WebSocket.Listener() {
			@Override
			public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
				partial.append(data);
				if (last) {
					frames.add(partial.toString());
					partial.setLength(0);
				}
				webSocket.request(1);
				return null;
			}

			@Override
			public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
				closed.complete(statusCode);
				return null;
			}

			@Override
			public void onError(WebSocket webSocket, Throwable error) {
				closed.complete(-1);
			}

			@Override
			public void onOpen(WebSocket webSocket) {
				webSocket.request(1);
			}
		};

		void send(String frame) {
			socket.sendText(frame, true).join();
		}

		/** The next frame of this type; other types (such as unread updates) are skipped. */
		JsonNode next(String type) throws Exception {
			return nextOf(type);
		}

		JsonNode nextOf(String... types) throws Exception {
			long deadline = System.currentTimeMillis() + 5000;
			while (System.currentTimeMillis() < deadline) {
				String frame = frames.poll(200, TimeUnit.MILLISECONDS);
				if (frame != null) {
					JsonNode node = json.readTree(frame);
					if (List.of(types).contains(node.path("type").asText())) {
						return node;
					}
				}
			}
			throw new AssertionError("No " + List.of(types) + " frame arrived");
		}

		JsonNode pollQuietly() throws Exception {
			String frame = frames.poll(500, TimeUnit.MILLISECONDS);
			return frame == null ? null : json.readTree(frame);
		}

		int awaitClose() throws Exception {
			return closed.get(5, TimeUnit.SECONDS);
		}

	}

}
