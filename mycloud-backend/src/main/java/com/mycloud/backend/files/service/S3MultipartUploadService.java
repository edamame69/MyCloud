package com.mycloud.backend.files.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedPart;

import java.time.Duration;
import java.util.List;

@Service
public class S3MultipartUploadService {
    private static final long DEFAULT_PART_SIZE_BYTES = 8L * 1024 * 1024;
    private static final long MAX_PART_SIZE_BYTES = 5L * 1024 * 1024 * 1024;
    private static final int MAX_PARTS = 10_000;
    private static final Duration COMPLETE_TIMEOUT = Duration.ofMinutes(5);

    private final String bucket;
    private final String region;

    public S3MultipartUploadService(@Value("${mycloud.s3.bucket}") String bucket,
                                   @Value("${mycloud.s3.region}") String region) {
        this.bucket = bucket;
        this.region = region;
    }

    public long partSizeBytes(long fileSizeBytes) {
        if (fileSizeBytes > MAX_PART_SIZE_BYTES * MAX_PARTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tệp vượt quá dung lượng tải lên cho phép");
        }
        long minimumPartSize = Math.ceilDiv(fileSizeBytes, MAX_PARTS);
        return Math.max(DEFAULT_PART_SIZE_BYTES, minimumPartSize);
    }

    public String initiate(String objectKey, String contentType) {
        try (S3Client client = createClient()) {
            return client.createMultipartUpload(request -> request
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(contentType)).uploadId();
        } catch (SdkException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Không thể khởi tạo phiên tải lên", exception);
        }
    }

    public void abort(String objectKey, String uploadId) {
        try (S3Client client = createClient()) {
            client.abortMultipartUpload(request -> request.bucket(bucket).key(objectKey).uploadId(uploadId));
        }
    }

    public String complete(String objectKey, String uploadId, long sizeBytes, List<CompletedPart> parts) {
        CompleteMultipartUploadRequest request = CompleteMultipartUploadRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .uploadId(uploadId)
                .mpuObjectSize(sizeBytes)
                .multipartUpload(upload -> upload.parts(parts))
                .overrideConfiguration(config -> config.apiCallTimeout(COMPLETE_TIMEOUT))
                .build();
        try (S3Client client = createClient()) {
            return client.completeMultipartUpload(request).versionId();
        }
    }

    private S3Client createClient() {
        if (bucket.isBlank() || region.isBlank()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Chưa cấu hình kho lưu trữ tệp");
        }
        return S3Client.builder().region(Region.of(region))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(10)))
                .build();
    }
}
