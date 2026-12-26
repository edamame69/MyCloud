package com.mycloud.backend.files.service;

import com.mycloud.backend.files.exception.UploadVerificationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.time.Duration;
import java.util.Optional;

@Service
public class S3ObjectMetadataService {
    private final String bucket;
    private final String region;

    public S3ObjectMetadataService(@Value("${mycloud.s3.bucket}") String bucket,
                                   @Value("${mycloud.s3.region}") String region) {
        this.bucket = bucket;
        this.region = region;
    }

    public Optional<HeadObjectResponse> headObject(String key) {
        return headObject(key, null);
    }

    public Optional<HeadObjectResponse> headObject(String key, String versionId) {
        return inspect(key, versionId, null);
    }

    public Optional<HeadObjectResponse> headWithChecksum(String key) {
        return inspect(key, null, "ENABLED");
    }

    private Optional<HeadObjectResponse> inspect(String key, String versionId, String checksumMode) {
        if (bucket.isBlank() || region.isBlank()) {
            throw new UploadVerificationException("MYCLOUD_S3_BUCKET and MYCLOUD_S3_REGION must be configured", null);
        }
        // shortcut: opens a client per verification, reuse one client when upload traffic grows.
        try (S3Client client = S3Client.builder().region(Region.of(region))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(10)))
                .build()) {
            HeadObjectRequest request = HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .versionId(versionId)
                    .checksumMode(checksumMode)
                    .build();
            return Optional.of(client.headObject(request));
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) {
                return Optional.empty();
            }
            throw new UploadVerificationException("S3 HeadObject returned HTTP " + exception.statusCode(), exception);
        } catch (SdkException exception) {
            throw new UploadVerificationException("S3 HeadObject failed (" + exception.getClass().getSimpleName() + ")", exception);
        }
    }
}
