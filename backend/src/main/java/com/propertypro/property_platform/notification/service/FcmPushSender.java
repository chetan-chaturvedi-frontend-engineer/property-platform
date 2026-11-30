package com.propertypro.property_platform.notification.service;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * Sends through the Firebase Cloud Messaging HTTP v1 API (Android directly, iOS through APNs). Authenticates with
 * a short-lived OAuth token obtained with the service account key. Logs carry status codes only: never device
 * tokens, credentials, message text or response bodies.
 */
@Slf4j
public class FcmPushSender implements PushSender {

	private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
	/** A token is renewed this long before Google would reject it. */
	private static final Duration RENEW_EARLY = Duration.ofMinutes(5);

	private final FcmCredentials credentials;
	private final RestClient client;
	private final String sendUrl;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	private String accessToken;
	private Instant accessTokenRenewAt = Instant.MIN;

	public FcmPushSender(FcmCredentials credentials, String baseUrl, RestClient client, ObjectMapper objectMapper,
			Clock clock) {
		this.credentials = credentials;
		this.client = client;
		this.sendUrl = baseUrl + "/v1/projects/" + credentials.projectId() + "/messages:send";
		this.objectMapper = objectMapper;
		this.clock = clock;
	}

	@Override
	public boolean enabled() {
		return true;
	}

	@Override
	public Result send(String deviceToken, PushMessage message) {
		Map<String, Object> request = Map.of("message", Map.of(
				"token", deviceToken,
				"notification", Map.of("title", message.title(), "body", message.body()),
				"data", message.data(),
				"android", Map.of("priority", "HIGH"),
				"apns", Map.of("headers", Map.of("apns-priority", "10"),
						"payload", Map.of("aps", Map.of("sound", "default")))));
		try {
			try {
				post(request);
			}
			catch (RestClientResponseException ex) {
				if (ex.getStatusCode().value() != 401) {
					throw ex;
				}
				// The cached token was revoked early: get a new one and try once more.
				forgetAccessToken();
				post(request);
			}
			return Result.SENT;
		}
		catch (RestClientResponseException ex) {
			if (isInvalidToken(ex.getStatusCode(), ex.getResponseBodyAsString())) {
				return Result.INVALID_TOKEN;
			}
			log.warn("FCM rejected a push status={}", ex.getStatusCode().value());
			return Result.FAILED;
		}
		catch (RestClientException | IllegalStateException ex) {
			log.warn("FCM push could not be sent ({})", ex.getClass().getSimpleName());
			return Result.FAILED;
		}
	}

	private void post(Map<String, Object> request) {
		client.post().uri(sendUrl)
			.headers(headers -> headers.setBearerAuth(accessToken()))
			.contentType(MediaType.APPLICATION_JSON)
			.body(request)
			.retrieve().toBodilessEntity();
	}

	/**
	 * {@code UNREGISTERED}: the app was uninstalled or the token expired. {@code INVALID_ARGUMENT} counts only when
	 * it names the token, so a fault in the payload can never wipe every device.
	 */
	private boolean isInvalidToken(HttpStatusCode status, String body) {
		if (status.value() != 404 && status.value() != 400) {
			return false;
		}
		try {
			for (JsonNode detail : objectMapper.readTree(body).path("error").path("details")) {
				if (status.value() == 404 && "UNREGISTERED".equals(detail.path("errorCode").asString(""))) {
					return true;
				}
				if (status.value() == 400) {
					for (JsonNode violation : detail.path("fieldViolations")) {
						if ("message.token".equals(violation.path("field").asString(""))) {
							return true;
						}
					}
				}
			}
		}
		catch (RuntimeException ex) {
			log.warn("Unreadable FCM error response status={}", status.value());
		}
		return false;
	}

	private synchronized String accessToken() {
		Instant now = clock.instant();
		if (accessToken == null || !now.isBefore(accessTokenRenewAt)) {
			MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
			form.add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
			form.add("assertion", assertion(now));
			JsonNode response = objectMapper.readTree(client.post().uri(credentials.tokenUri())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.body(form)
				.retrieve().body(String.class));
			String token = response.path("access_token").asString("");
			if (token.isBlank()) {
				throw new IllegalStateException("No access token in the OAuth response");
			}
			accessToken = token;
			accessTokenRenewAt = now.plusSeconds(response.path("expires_in").asLong(3600)).minus(RENEW_EARLY);
		}
		return accessToken;
	}

	private synchronized void forgetAccessToken() {
		accessToken = null;
	}

	private String assertion(Instant now) {
		JWTClaimsSet claims = new JWTClaimsSet.Builder()
			.issuer(credentials.clientEmail())
			.claim("scope", SCOPE)
			.audience(credentials.tokenUri().toString())
			.issueTime(Date.from(now))
			.expirationTime(Date.from(now.plus(Duration.ofHours(1))))
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
		try {
			jwt.sign(new RSASSASigner(credentials.privateKey()));
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Could not sign the OAuth assertion");
		}
		return jwt.serialize();
	}

}
