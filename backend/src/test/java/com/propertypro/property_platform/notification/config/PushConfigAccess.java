package com.propertypro.property_platform.notification.config;

import com.propertypro.property_platform.notification.service.FcmProperties;
import com.propertypro.property_platform.notification.service.PushSender;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** Lets tests build the sender exactly as the application does. */
public final class PushConfigAccess {

	private PushConfigAccess() {
	}

	public static PushSender sender(FcmProperties properties, ObjectMapper objectMapper) {
		return new PushConfig().pushSender(properties, objectMapper, Clock.systemUTC());
	}

}
