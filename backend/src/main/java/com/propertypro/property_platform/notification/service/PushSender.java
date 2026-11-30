package com.propertypro.property_platform.notification.service;

/** The push provider. Implementations must not log device tokens or message text. */
public interface PushSender {

	enum Result {

		SENT,
		/** The provider says this token will never work again; the device is removed. */
		INVALID_TOKEN,
		/** Not delivered for another reason; the device is kept. */
		FAILED

	}

	/** False when no provider is configured: nothing is looked up or sent. */
	boolean enabled();

	Result send(String deviceToken, PushMessage message);

}
