package com.mycloud.backend.files.service;

import com.mycloud.backend.files.exception.UploadUrlSigningException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.time.Duration;

@Service
public class S3UploadUrlService {
    private static final Duration SIGNATURE_DURATION = Duration.ofMinutes(5);

    private final String bucket;
    private final String region;

    public S3UploadUrlService(@Value("${mycloud.s3.bucket}") String bucket,
                              @Value("${mycloud.s3.region}") String region) {
        this.bucket = bucket;
        this.region = region;
    }

    public PresignedPutObjectRequest presign(String key) {
        return presign(key, null);
    }

    public PresignedPutObjectRequest presign(String key, String checksum) {
        PutObjectRequest put = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .checksumSHA256(checksum)
                .build();
        try (S3Presigner presigner = createPresigner()) {
            return presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(SIGNATURE_DURATION)
                    .putObjectRequest(put)
                    .build());
        } catch (SdkException exception) {
            throw new UploadUrlSigningException("AWS SDK could not sign the upload URL ("
                    + exception.getClass().getSimpleName() + ")", exception);
        }
    }

    public PresignedUploadPartRequest presignPart(String objectKey, String uploadId, int partNumber) {
        UploadPartRequest part = UploadPartRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .uploadId(uploadId)
                .partNumber(partNumber)
                .build();
        try (S3Presigner presigner = createPresigner()) {
            return presigner.presignUploadPart(UploadPartPresignRequest.builder()
                    .signatureDuration(SIGNATURE_DURATION)
                    .uploadPartRequest(part)
                    .build());
        } catch (SdkException exception) {
            throw new UploadUrlSigningException("AWS SDK could not sign the part upload URL ("
                    + exception.getClass().getSimpleName() + ")", exception);
        }
    }

    private S3Presigner createPresigner() {
        if (bucket.isBlank() || region.isBlank()) {
            throw new UploadUrlSigningException("MYCLOUD_S3_BUCKET and MYCLOUD_S3_REGION must be configured", null);
        }
        return S3Presigner.builder().region(Region.of(region)).build();
    }
}
