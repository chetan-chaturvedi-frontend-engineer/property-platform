package com.propertypro.property_platform.notification.service;

/** Used while no push credentials are configured. */
public class DisabledPushSender implements PushSender {

	@Override
	public boolean enabled() {
		return false;
	}

	@Override
	public Result send(String deviceToken, PushMessage message) {
		return Result.FAILED;
	}

}
