package com.mycloud.backend.files.service;

import com.mycloud.backend.files.exception.DownloadUrlSigningException;
import com.mycloud.backend.files.exception.UploadUrlSigningException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;
import java.util.UUID;

@Service
public class S3DownloadUrlService {
    private final String bucket;
    private final String region;

    public S3DownloadUrlService(@Value("${mycloud.s3.bucket}") String bucket,
                                @Value("${mycloud.s3.region}") String region) {
        this.bucket = bucket;
        this.region = region;
    }

    public String presign(String objectKey, String versionId) {
        if (bucket.isBlank() || region.isBlank()) {
            throw new DownloadUrlSigningException("MYCLOUD_S3_BUCKET and MYCLOUD_S3_REGION must be configured", null);
        }
        GetObjectRequest get = GetObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .versionId(versionId)
                .build();

        try (S3Presigner presigner = S3Presigner.builder().region(Region.of(region)).build()) {
            GetObjectPresignRequest request = GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(5))
                    .getObjectRequest(get)
                    .build();

            return presigner.presignGetObject(request).url().toString();
        } catch (SdkException exception) {
            throw new DownloadUrlSigningException("AWS SDK could not sign the download URL ("
                    + exception.getClass().getSimpleName() + ")", exception);
        }
    }
}
