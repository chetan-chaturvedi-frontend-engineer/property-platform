package com.propertypro.property_platform.notification;

import com.propertypro.property_platform.notification.config.PushConfigAccess;
import com.propertypro.property_platform.notification.service.FcmCredentials;
import com.propertypro.property_platform.notification.service.FcmProperties;
import com.propertypro.property_platform.notification.service.FcmPushSender;
import com.propertypro.property_platform.notification.service.PushMessage;
import com.propertypro.property_platform.notification.service.PushSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The FCM HTTP v1 calls, against a mock server and a throwaway key. */
class FcmPushSenderTests {

	private static final String TOKEN_URI = "https://oauth.test/token";
	private static final String SEND = "https://fcm.test/v1/projects/demo-project/messages:send";
	private static final PushMessage MESSAGE = new PushMessage("Title", "Body", Map.of("type", "lead_assigned"));

	private final ObjectMapper objectMapper = JsonMapper.builder().build();

	@TempDir
	Path folder;

	private MockRestServiceServer server;
	private PushSender sender;

	@BeforeEach
	void setUp() throws Exception {
		RestClient.Builder builder = RestClient.builder();
		server = MockRestServiceServer.bindTo(builder).build();
		sender = new FcmPushSender(FcmCredentials.load(keyFile(), objectMapper), "https://fcm.test", builder.build(),
				objectMapper, Clock.systemUTC());
	}

	@Test
	void signsInOnceAndSendsTheMessage() {
		oauth("access-1");
		server.expect(ExpectedCount.twice(), requestTo(SEND))
			.andExpect(header("Authorization", "Bearer access-1"))
			.andExpect(jsonPath("$.message.token").value("device"))
			.andExpect(jsonPath("$.message.notification.title").value("Title"))
			.andExpect(jsonPath("$.message.data.type").value("lead_assigned"))
			.andExpect(jsonPath("$.message.android.priority").value("HIGH"))
			.andExpect(jsonPath("$.message.apns.payload.aps.sound").value("default"))
			.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

		assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.SENT);
		assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.SENT);
		server.verify();
	}

	@Test
	void anUnregisteredTokenIsInvalid() {
		oauth("access-1");
		fails(HttpStatus.NOT_FOUND, """
				{"error":{"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}""");

		assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.INVALID_TOKEN);
	}

	@Test
	void aMalformedTokenIsInvalid() {
		oauth("access-1");
		fails(HttpStatus.BAD_REQUEST, """
				{"error":{"status":"INVALID_ARGUMENT","details":[{"fieldViolations":[{"field":"message.token"}]}]}}""");

		assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.INVALID_TOKEN);
	}

	@Test
	void otherFailuresKeepTheDevice() {
		oauth("access-1");
		fails(HttpStatus.BAD_REQUEST, """
				{"error":{"status":"INVALID_ARGUMENT","details":[{"fieldViolations":[{"field":"message.data"}]}]}}""");
		fails(HttpStatus.NOT_FOUND, "{\"error\":{\"status\":\"NOT_FOUND\"}}");
		fails(HttpStatus.SERVICE_UNAVAILABLE, "not json");

		for (int i = 0; i < 3; i++) {
			assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.FAILED);
		}
		server.verify();
	}

	@Test
	void aRevokedAccessTokenIsRenewedOnce() {
		oauth("old");
		fails(HttpStatus.UNAUTHORIZED, "{}");
		oauth("new");
		server.expect(requestTo(SEND)).andExpect(header("Authorization", "Bearer new"))
			.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

		assertThat(sender.send("device", MESSAGE)).isEqualTo(PushSender.Result.SENT);
		server.verify();
	}

	@Test
	void pushIsOffWithoutCredentialsOrWithABrokenFile() throws IOException {
		assertThat(PushConfigAccess.sender(new FcmProperties("", "https://fcm.test"), objectMapper).enabled())
			.isFalse();
		assertThat(PushConfigAccess
			.sender(new FcmProperties(folder.resolve("missing.json").toString(), "https://fcm.test"), objectMapper)
			.enabled()).isFalse();
		Path broken = Files.writeString(folder.resolve("broken.json"), "{\"private_key\": \"secret-material\"}");
		assertThat(PushConfigAccess.sender(new FcmProperties(broken.toString(), "https://fcm.test"), objectMapper)
			.enabled()).isFalse();
		assertThatThrownBy(() -> FcmCredentials.load(broken, objectMapper))
			.hasMessageNotContaining("secret-material");
	}

	private void oauth(String accessToken) {
		server.expect(requestTo(TOKEN_URI))
			.andRespond(withSuccess("{\"access_token\":\"%s\",\"expires_in\":3600}".formatted(accessToken),
					MediaType.APPLICATION_JSON));
	}

	private void fails(HttpStatus status, String body) {
		server.expect(requestTo(SEND))
			.andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
	}

	private Path keyFile() throws IOException, NoSuchAlgorithmException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
		// Built at run time so no key, not even a fake one, is stored in the repository.
		String pem = "-----BEGIN " + "PRIVATE KEY-----\\n" + key + "\\n-----END " + "PRIVATE KEY-----\\n";
		return Files.writeString(folder.resolve("service-account.json"), """
				{"project_id":"demo-project","client_email":"push@demo-project.test","private_key":"%s",
				 "token_uri":"%s"}""".formatted(pem, TOKEN_URI));
	}

}
