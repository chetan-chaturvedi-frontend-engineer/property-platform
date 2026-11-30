package com.propertypro.property_platform.notification.service;

import java.util.Map;

/** What one device is sent: the visible text, and string data the app uses to open the right screen. */
public record PushMessage(String title, String body, Map<String, String> data) {

	@Override
	public String toString() {
		return "PushMessage[type=" + data.get("type") + "]";
	}

}
