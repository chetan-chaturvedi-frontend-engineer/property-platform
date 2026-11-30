package com.propertypro.property_platform.notification.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Firebase Cloud Messaging settings ({@code app.push.fcm.*}). Push stays off until {@code credentialsFile} is set.
 *
 * @param credentialsFile path of the Firebase service account JSON key, kept outside the repository
 * @param baseUrl         the FCM HTTP v1 API
 */
@ConfigurationProperties("app.push.fcm")
public record FcmProperties(@DefaultValue("") String credentialsFile,
		@DefaultValue("https://fcm.googleapis.com") String baseUrl) {
}
