package com.propertypro.property_platform.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * One app installation that can receive pushes ({@code device_tokens}). Written with an upsert (see
 * {@code DeviceTokenRepository.upsert}), so it is read-only as an entity. The token is a credential for reaching
 * the device: never log it.
 */
@Entity
@Table(name = "device_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeviceToken {

	public static final int TOKEN_MAX_LENGTH = 512;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "session_id", nullable = false, updatable = false)
	private UUID sessionId;

	@Column(nullable = false, updatable = false, length = TOKEN_MAX_LENGTH)
	private String token;

	@Column(nullable = false, updatable = false, length = 10)
	private DevicePlatform platform;

	@Column(name = "created_at", nullable = false, updatable = false, insertable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false, updatable = false, insertable = false)
	private Instant updatedAt;

}
