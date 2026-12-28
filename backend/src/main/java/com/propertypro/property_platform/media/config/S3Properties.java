package com.propertypro.property_platform.media.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;

/**
 * Object storage settings ({@code app.media.s3.*}), used when {@code app.media.storage=s3}. Credentials
 * are not configured here: the AWS SDK takes them from the task or instance role, or from
 * {@code AWS_ACCESS_KEY_ID} / {@code AWS_SECRET_ACCESS_KEY}.
 *
 * @param bucket          existing private bucket
 * @param endpoint        only for S3-compatible services other than AWS; blank for AWS
 * @param pathStyleAccess address the bucket in the path, as most local stand-ins need
 */
@ConfigurationProperties("app.media.s3")
public record S3Properties(
		String bucket,
		String region,
		URI endpoint,
		@DefaultValue("false") boolean pathStyleAccess) {
}
