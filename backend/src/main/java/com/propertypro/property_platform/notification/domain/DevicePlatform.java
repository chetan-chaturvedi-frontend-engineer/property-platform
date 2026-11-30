package com.propertypro.property_platform.notification.domain;

import com.propertypro.property_platform.common.persistence.PersistableEnum;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** The operating system of a registered device. Keep in sync with {@code chk_device_tokens_platform}. */
@Getter
@RequiredArgsConstructor
public enum DevicePlatform implements PersistableEnum {

	ANDROID("android"),
	IOS("ios");

	/** Accepted request values, for {@code @Pattern}. */
	public static final String VALUES = "android|ios";

	private final String value;

	public static DevicePlatform fromValue(String value) {
		return PersistableEnum.fromValue(DevicePlatform.class, value);
	}

}
