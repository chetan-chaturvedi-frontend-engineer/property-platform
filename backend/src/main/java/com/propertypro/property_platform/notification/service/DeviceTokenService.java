package com.propertypro.property_platform.notification.service;

import com.propertypro.property_platform.auth.service.TokenService;
import com.propertypro.property_platform.notification.domain.DeviceToken;
import com.propertypro.property_platform.notification.exception.NotificationExceptions;
import com.propertypro.property_platform.notification.repository.DeviceTokenRepository;
import com.propertypro.property_platform.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.propertypro.property_platform.security.Permissions.NOTIFICATION_LIST;

/** The devices a user receives pushes on. Tokens are never logged. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceTokenService {

	static final int MAX_DEVICES_PER_USER = 10;

	private final DeviceTokenRepository repository;
	private final TokenService sessions;
	private final Clock clock;

	/**
	 * Registers the caller's device for this login, or refreshes it. A token already registered to another account
	 * (someone else signed in on this phone) moves to the caller. Needs {@code NOTIFICATION_LIST}: whoever may read
	 * their notifications may receive them.
	 */
	@Transactional
	public void register(CurrentActor actor, UUID sessionId, String token, String platform) {
		if (!actor.has(NOTIFICATION_LIST)) {
			throw NotificationExceptions.actionForbidden();
		}
		repository.upsert(actor.userId(), sessionId, token, platform, clock.instant());
		repository.deleteOtherTokensOfSession(sessionId, token);
		repository.deleteBeyondNewest(actor.userId(), MAX_DEVICES_PER_USER);
		log.info("Device registered for push userId={} platform={}", actor.userId(), platform);
	}

	/** Idempotent, and silent about tokens that are unknown or someone else's. */
	@Transactional
	public void unregister(CurrentActor actor, String token) {
		if (repository.deleteByTokenAndUserId(token, actor.userId()) > 0) {
			log.info("Device removed from push userId={}", actor.userId());
		}
	}

	/**
	 * The user's devices whose login is still live: logged out, expired and blocked sessions get nothing. Its own
	 * transaction, since callers run after the originating one committed.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
	public List<DeviceToken> reachableDevices(Long userId) {
		List<DeviceToken> devices = repository.findByUserId(userId);
		if (devices.isEmpty()) {
			return devices;
		}
		Set<UUID> live = sessions.activeSessionIds(userId,
				devices.stream().map(DeviceToken::getSessionId).collect(Collectors.toSet()));
		return devices.stream().filter(device -> live.contains(device.getSessionId())).toList();
	}

	/** Drops a device whose token the push provider reports as invalid. */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void removeInvalid(DeviceToken device) {
		repository.deleteByIdAndSessionId(device.getId(), device.getSessionId());
		log.info("Invalid push token removed userId={} deviceId={}", device.getUserId(), device.getId());
	}

}
