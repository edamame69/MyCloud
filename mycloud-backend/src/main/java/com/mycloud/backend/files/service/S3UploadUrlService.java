package com.mycloud.backend.files.service;

import com.mycloud.backend.files.exception.UploadUrlSigningException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;

@Service
public class S3UploadUrlService {
    private final String bucket;
    private final String region;

    public S3UploadUrlService(@Value("${mycloud.s3.bucket}") String bucket,
                              @Value("${mycloud.s3.region}") String region) {
        this.bucket = bucket;
        this.region = region;
    }

    public PresignedPutObjectRequest presign(String key) {
        if (bucket.isBlank() || region.isBlank()) {
            throw new UploadUrlSigningException("MYCLOUD_S3_BUCKET and MYCLOUD_S3_REGION must be configured", null);
        }
        PutObjectRequest put = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build();
        try (S3Presigner presigner = S3Presigner.builder().region(Region.of(region)).build()) {
            return presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(5))
                    .putObjectRequest(put)
                    .build());
        } catch (SdkException exception) {
            throw new UploadUrlSigningException("AWS SDK could not sign the upload URL ("
                    + exception.getClass().getSimpleName() + ")", exception);
        }
    }
}
