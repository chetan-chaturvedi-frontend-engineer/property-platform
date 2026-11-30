package com.propertypro.property_platform.notification.config;

import com.propertypro.property_platform.notification.service.DisabledPushSender;
import com.propertypro.property_platform.notification.service.FcmCredentials;
import com.propertypro.property_platform.notification.service.FcmProperties;
import com.propertypro.property_platform.notification.service.FcmPushSender;
import com.propertypro.property_platform.notification.service.PushSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;

/**
 * Push delivery: the provider and its executor. Calls to the provider are slow compared with writing a notification,
 * so they run on their own pool; {@code app.notification.async=false} (the test profile) runs them inline.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
public class PushConfig {

	public static final String EXECUTOR = "pushExecutor";

	/** A missing or broken key file turns push off; it never stops the API from starting. */
	@Bean
	PushSender pushSender(FcmProperties properties, ObjectMapper objectMapper, Clock clock) {
		if (properties.credentialsFile().isBlank()) {
			log.info("Push notifications are off: app.push.fcm.credentials-file is not set");
			return new DisabledPushSender();
		}
		try {
			FcmCredentials credentials = FcmCredentials.load(Path.of(properties.credentialsFile()), objectMapper);
			SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
			factory.setConnectTimeout(Duration.ofSeconds(5));
			factory.setReadTimeout(Duration.ofSeconds(10));
			log.info("Push notifications are on projectId={}", credentials.projectId());
			return new FcmPushSender(credentials, properties.baseUrl(),
					RestClient.builder().requestFactory(factory).build(), objectMapper, clock);
		}
		catch (IllegalStateException ex) {
			log.error("Push notifications are off: FCM credentials could not be loaded: {}", ex.getMessage());
			return new DisabledPushSender();
		}
	}

	@Bean(EXECUTOR)
	@ConditionalOnProperty(name = "app.notification.async", havingValue = "true", matchIfMissing = true)
	TaskExecutor asyncPushExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(4);
		executor.setQueueCapacity(1000);
		executor.setThreadNamePrefix("push-");
		// A push is best effort: the notification is already stored, so overflow is dropped, not thrown.
		executor.setRejectedExecutionHandler((task, pool) -> log.warn("Push dropped: the push queue is full"));
		return executor;
	}

	@Bean(EXECUTOR)
	@ConditionalOnProperty(name = "app.notification.async", havingValue = "false")
	TaskExecutor synchronousPushExecutor() {
		return new SyncTaskExecutor();
	}

}
