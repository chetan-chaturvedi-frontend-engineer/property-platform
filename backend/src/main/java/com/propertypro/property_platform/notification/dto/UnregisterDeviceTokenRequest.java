package com.propertypro.property_platform.notification.dto;

import com.propertypro.property_platform.notification.domain.DeviceToken;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UnregisterDeviceTokenRequest(@NotBlank @Size(max = DeviceToken.TOKEN_MAX_LENGTH) String token) {

	@Override
	public String toString() {
		return "UnregisterDeviceTokenRequest[]";
	}

}
