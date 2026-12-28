package com.propertypro.property_platform.media.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.media.storage", havingValue = "s3")
class S3Config {

	@Bean
	S3Client s3Client(S3Properties properties) {
		if (!StringUtils.hasText(properties.bucket()) || !StringUtils.hasText(properties.region())) {
			throw new IllegalStateException("app.media.storage=s3 needs MEDIA_S3_BUCKET and MEDIA_S3_REGION");
		}
		S3ClientBuilder builder = S3Client.builder()
			.region(Region.of(properties.region()))
			.forcePathStyle(properties.pathStyleAccess());
		if (properties.endpoint() != null && StringUtils.hasText(properties.endpoint().toString())) {
			builder.endpointOverride(properties.endpoint());
		}
		return builder.build();
	}

}
