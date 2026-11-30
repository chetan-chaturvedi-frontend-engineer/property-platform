package com.propertypro.property_platform.notification.repository;

import com.propertypro.property_platform.notification.domain.DeviceToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DeviceTokenRepository extends JpaRepository<DeviceToken, Long> {

	List<DeviceToken> findByUserId(Long userId);

	/** One statement, so two registrations of the same token cannot clash on the unique index. */
	@Modifying
	@Query(value = """
			INSERT INTO device_tokens (user_id, session_id, token, platform, created_at, updated_at)
			VALUES (:userId, :sessionId, :token, :platform, :now, :now)
			ON CONFLICT (token) DO UPDATE
			SET user_id = EXCLUDED.user_id, session_id = EXCLUDED.session_id, platform = EXCLUDED.platform,
			    updated_at = EXCLUDED.updated_at""", nativeQuery = true)
	void upsert(Long userId, UUID sessionId, String token, String platform, Instant now);

	/** A session is one installation: an older token of the same login has been replaced. */
	@Modifying
	@Query("delete from DeviceToken d where d.sessionId = :sessionId and d.token <> :token")
	int deleteOtherTokensOfSession(UUID sessionId, String token);

	/** Keeps the user's {@code keep} most recently registered devices. */
	@Modifying
	@Query(value = """
			DELETE FROM device_tokens WHERE user_id = :userId AND id NOT IN (
			  SELECT id FROM device_tokens WHERE user_id = :userId ORDER BY updated_at DESC, id DESC LIMIT :keep)""",
			nativeQuery = true)
	int deleteBeyondNewest(Long userId, int keep);

	@Modifying
	@Query("delete from DeviceToken d where d.token = :token and d.userId = :userId")
	int deleteByTokenAndUserId(String token, Long userId);

	/** Scoped to the session that was sent to: a token registered again meanwhile, by a new login, is kept. */
	@Modifying
	@Query("delete from DeviceToken d where d.id = :id and d.sessionId = :sessionId")
	int deleteByIdAndSessionId(Long id, UUID sessionId);

}
