package com.propertypro.property_platform.notification.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** The parts of a Google service account key needed to call FCM. Secret: never log or return it. */
public record FcmCredentials(String projectId, String clientEmail, RSAPrivateKey privateKey, URI tokenUri) {

	/**
	 * @throws IllegalStateException when the file is missing, unreadable or not a service account key; the message
	 * never includes file contents
	 */
	public static FcmCredentials load(Path file, ObjectMapper objectMapper) {
		try {
			JsonNode json = objectMapper.readTree(Files.readString(file));
			String pem = required(json, "private_key").replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
			RSAPrivateKey key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
				.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
			return new FcmCredentials(required(json, "project_id"), required(json, "client_email"), key,
					URI.create(required(json, "token_uri")));
		}
		catch (IOException ex) {
			throw new IllegalStateException("the file cannot be read (" + ex.getClass().getSimpleName() + ")");
		}
		catch (GeneralSecurityException | RuntimeException ex) {
			// Parser messages can quote the input, so only the kind of failure is reported.
			throw new IllegalStateException(
					"the file is not a service account key (" + ex.getClass().getSimpleName() + ")");
		}
	}

	private static String required(JsonNode json, String field) {
		String value = json.path(field).asString("");
		if (value.isBlank()) {
			throw new IllegalStateException("missing " + field);
		}
		return value;
	}

	@Override
	public String toString() {
		return "FcmCredentials[projectId=" + projectId + "]";
	}

}
