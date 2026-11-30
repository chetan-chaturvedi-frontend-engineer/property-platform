package com.propertypro.property_platform.notification.api;

import com.propertypro.property_platform.config.OpenApiConfig;
import com.propertypro.property_platform.notification.dto.RegisterDeviceTokenRequest;
import com.propertypro.property_platform.notification.dto.UnregisterDeviceTokenRequest;
import com.propertypro.property_platform.notification.service.DeviceTokenService;
import com.propertypro.property_platform.security.CurrentActor;
import com.propertypro.property_platform.security.ActiveSessionValidator;
import com.propertypro.property_platform.security.ratelimit.RateLimitProperties;
import com.propertypro.property_platform.security.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The caller's push devices (mobile app). The owner and session always come from the access token. */
@RestController
@RequestMapping(path = "/api/v1/device-tokens")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@Tag(name = "Push devices", description = "Devices that receive the caller's push notifications")
@RequiredArgsConstructor
public class DeviceTokenController {

	private final DeviceTokenService deviceTokenService;
	private final RateLimiter rateLimiter;
	private final RateLimitProperties limits;

	@Operation(summary = "Register this device (NOTIFICATION_LIST)",
			description = "Idempotent; call after login and whenever the token changes.")
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void register(CurrentActor actor, @AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody RegisterDeviceTokenRequest request) {
		rateLimiter.acquire("device-token:write:user:" + actor.userId(), limits.deviceTokenWriteUser());
		deviceTokenService.register(actor, UUID.fromString(jwt.getClaimAsString(ActiveSessionValidator.SESSION_CLAIM)),
				request.token(), request.platform());
	}

	@Operation(summary = "Remove this device", description = "Idempotent. The token is sent in the body, never the URL.")
	@PostMapping(path = "/unregister", consumes = MediaType.APPLICATION_JSON_VALUE)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void unregister(CurrentActor actor, @Valid @RequestBody UnregisterDeviceTokenRequest request) {
		rateLimiter.acquire("device-token:write:user:" + actor.userId(), limits.deviceTokenWriteUser());
		deviceTokenService.unregister(actor, request.token());
	}

}
