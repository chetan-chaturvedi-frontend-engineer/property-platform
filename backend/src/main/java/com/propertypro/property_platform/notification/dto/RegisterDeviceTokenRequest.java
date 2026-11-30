package com.propertypro.property_platform.notification.dto;

import com.propertypro.property_platform.notification.domain.DevicePlatform;
import com.propertypro.property_platform.notification.domain.DeviceToken;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterDeviceTokenRequest(
		@NotBlank @Size(max = DeviceToken.TOKEN_MAX_LENGTH)
		@Pattern(regexp = "\\S*", message = "must not contain spaces") String token,
		@NotNull @Pattern(regexp = DevicePlatform.VALUES, message = "must be android or ios") String platform) {

	/** The token is a credential for reaching the device. */
	@Override
	public String toString() {
		return "RegisterDeviceTokenRequest[platform=" + platform + "]";
	}

}
