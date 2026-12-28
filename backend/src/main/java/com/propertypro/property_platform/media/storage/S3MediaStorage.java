package com.propertypro.property_platform.media.storage;

import com.propertypro.property_platform.media.config.S3Properties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * {@link MediaStorage} in a private S3 (or S3-compatible) bucket. Objects are never public; downloads
 * still stream through the authorized API endpoints.
 */
@Component
@ConditionalOnProperty(name = "app.media.storage", havingValue = "s3")
public class S3MediaStorage implements MediaStorage {

	private final S3Client s3;
	private final String bucket;

	public S3MediaStorage(S3Client s3, S3Properties properties) {
		this.s3 = s3;
		this.bucket = properties.bucket();
	}

	@Override
	public void put(String key, InputStream content) throws IOException {
		StorageKeys.require(key);
		// S3 needs the length up front and may retry, so spool to disk rather than hold the file in memory.
		Path temp = Files.createTempFile("upload-", ".tmp");
		try {
			Files.copy(content, temp, StandardCopyOption.REPLACE_EXISTING);
			s3.putObject(request -> request.bucket(bucket).key(key), RequestBody.fromFile(temp));
		}
		catch (SdkException ex) {
			throw new IOException("Could not write to object storage", ex);
		}
		finally {
			Files.deleteIfExists(temp);
		}
	}

	@Override
	public Resource get(String key) {
		return new S3Resource(StorageKeys.require(key));
	}

	@Override
	public void delete(String key) throws IOException {
		StorageKeys.require(key);
		try {
			s3.deleteObject(request -> request.bucket(bucket).key(key));
		}
		catch (SdkException ex) {
			throw new IOException("Could not delete from object storage", ex);
		}
	}

	/** One stored object, read lazily. Metadata is fetched once per instance. */
	private final class S3Resource extends AbstractResource {

		private final String key;
		private HeadObjectResponse head;

		private S3Resource(String key) {
			this.key = key;
		}

		/** False only when the object is missing; other failures (permissions, outage) are thrown. */
		@Override
		public boolean exists() {
			try {
				head();
				return true;
			}
			catch (FileNotFoundException ex) {
				return false;
			}
		}

		// The inherited versions would download the whole object to answer these.
		@Override
		public long contentLength() throws IOException {
			return head().contentLength();
		}

		@Override
		public long lastModified() throws IOException {
			return head().lastModified().toEpochMilli();
		}

		@Override
		public String getFilename() {
			return key.substring(key.lastIndexOf('/') + 1);
		}

		@Override
		public InputStream getInputStream() throws IOException {
			try {
				return s3.getObject(request -> request.bucket(bucket).key(key));
			}
			catch (NoSuchKeyException ex) {
				throw new FileNotFoundException(getDescription() + " does not exist");
			}
			catch (SdkException ex) {
				throw new IOException("Could not read from object storage", ex);
			}
		}

		@Override
		public String getDescription() {
			return "S3 object [" + key + "]";
		}

		private HeadObjectResponse head() throws FileNotFoundException {
			if (head == null) {
				try {
					head = s3.headObject(request -> request.bucket(bucket).key(key));
				}
				catch (S3Exception ex) {
					if (ex.statusCode() == 404) {
						throw new FileNotFoundException(getDescription() + " does not exist");
					}
					throw ex;
				}
			}
			return head;
		}

	}

}
