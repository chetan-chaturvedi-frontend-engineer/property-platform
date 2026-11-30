package com.propertypro.property_platform.notification.service;

import com.propertypro.property_platform.notification.config.PushConfig;
import com.propertypro.property_platform.notification.domain.DeviceToken;
import com.propertypro.property_platform.notification.event.NotificationCreatedEvent;
import com.propertypro.property_platform.user.service.UserSettingsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.HashMap;
import java.util.Map;

/**
 * Pushes every stored notification to the user's devices, after it committed and off the request thread. Holds no
 * database transaction while calling the provider.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PushDispatcher {

	private final PushSender sender;
	private final DeviceTokenService devices;
	private final UserSettingsService userSettings;

	@Async(PushConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onNotificationCreated(NotificationCreatedEvent event) {
		if (!sender.enabled()) {
			return;
		}
		try {
			if (!userSettings.pushEnabled(event.userId())) {
				return;
			}
			PushMessage message = new PushMessage(event.title(), event.body(), data(event));
			for (DeviceToken device : devices.reachableDevices(event.userId())) {
				if (sender.send(device.getToken(), message) == PushSender.Result.INVALID_TOKEN) {
					devices.removeInvalid(device);
				}
			}
		}
		catch (RuntimeException ex) {
			// The exception message could quote the statement or its values, so only its kind is logged.
			log.warn("Push could not be delivered notificationId={} ({})", event.notificationId(),
					ex.getClass().getSimpleName());
		}
	}

	/** The notification's ids plus what the app needs to route a tap; FCM data values must be strings. */
	private static Map<String, String> data(NotificationCreatedEvent event) {
		Map<String, String> data = new HashMap<>();
		if (event.data() != null) {
			event.data().forEach((key, value) -> data.put(key, String.valueOf(value)));
		}
		data.put("type", event.type().getValue());
		data.put("notificationId", String.valueOf(event.notificationId()));
		// So a phone now signed in to another account can ignore a late tap.
		data.put("userId", String.valueOf(event.userId()));
		return data;
	}

}
