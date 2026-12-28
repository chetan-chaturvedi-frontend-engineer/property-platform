package com.propertypro.property_platform.media.storage;

import java.util.regex.Pattern;

final class StorageKeys {

	/** Same rule as the media tables' {@code file_path} check constraints. */
	private static final Pattern KEY = Pattern.compile("^(?!.*\\.\\.)[A-Za-z0-9][A-Za-z0-9/_.-]*$");

	private StorageKeys() {
	}

	static String require(String key) {
		if (key == null || !KEY.matcher(key).matches()) {
			throw new IllegalArgumentException("Invalid storage key");
		}
		return key;
	}

}
