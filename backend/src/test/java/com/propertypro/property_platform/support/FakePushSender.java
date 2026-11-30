package com.propertypro.property_platform.support;

import com.propertypro.property_platform.notification.service.PushMessage;
import com.propertypro.property_platform.notification.service.PushSender;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records pushes instead of calling Firebase. Tokens in {@link #invalidTokens} are reported as invalid. */
public class FakePushSender implements PushSender {

	public record Sent(String token, PushMessage message) {
	}

	public final List<Sent> sent = new CopyOnWriteArrayList<>();
	public final Set<String> invalidTokens = ConcurrentHashMap.newKeySet();

	@Override
	public boolean enabled() {
		return true;
	}

	@Override
	public Result send(String deviceToken, PushMessage message) {
		if (invalidTokens.contains(deviceToken)) {
			return Result.INVALID_TOKEN;
		}
		sent.add(new Sent(deviceToken, message));
		return Result.SENT;
	}

	public void clear() {
		sent.clear();
		invalidTokens.clear();
	}

	@TestConfiguration(proxyBeanMethods = false)
	public static class Config {

		@Bean
		@Primary
		FakePushSender fakePushSender() {
			return new FakePushSender();
		}

	}

}
