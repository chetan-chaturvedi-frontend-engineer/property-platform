package com.propertypro.property_platform.media.storage;

import com.propertypro.property_platform.media.config.S3Properties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class S3MediaStorageTests {

	private final S3Client s3 = mock(S3Client.class);
	private final S3MediaStorage storage = new S3MediaStorage(s3, new S3Properties("media", "ap-south-1", null, false));

	@Test
	void sizeComesFromMetadataWithoutDownloading() throws IOException {
		when(s3.headObject(head())).thenReturn(HeadObjectResponse.builder().contentLength(42L).build());

		var resource = storage.get("banners/a.png");

		assertThat(resource.exists()).isTrue();
		assertThat(resource.contentLength()).isEqualTo(42);
		assertThat(resource.getFilename()).isEqualTo("a.png");
		verify(s3).headObject(head());
	}

	@Test
	void missingObjectDoesNotExist() {
		when(s3.headObject(head())).thenThrow(S3Exception.builder().statusCode(404).build());

		assertThat(storage.get("banners/a.png").exists()).isFalse();
	}

	@Test
	void accessDeniedIsNotReportedAsMissing() {
		when(s3.headObject(head())).thenThrow(S3Exception.builder().statusCode(403).build());

		assertThatThrownBy(() -> storage.get("banners/a.png").exists()).isInstanceOf(S3Exception.class);
	}

	@Test
	void failedUploadSurfacesAsIOException() {
		when(s3.putObject(ArgumentMatchers.<Consumer<PutObjectRequest.Builder>>any(),
				ArgumentMatchers.any(RequestBody.class)))
			.thenThrow(SdkClientException.create("down"));

		assertThatThrownBy(() -> storage.put("banners/a.png", new ByteArrayInputStream(new byte[] { 1 })))
			.isInstanceOf(IOException.class);
	}

	@Test
	void unsafeKeysNeverReachTheBucket() {
		assertThatThrownBy(() -> storage.get("../secret")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> storage.delete("/etc/passwd")).isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(s3);
	}

	private static Consumer<HeadObjectRequest.Builder> head() {
		return ArgumentMatchers.any();
	}

}
