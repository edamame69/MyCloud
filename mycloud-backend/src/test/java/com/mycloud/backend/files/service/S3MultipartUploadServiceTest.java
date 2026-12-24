package com.mycloud.backend.files.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.CompletedPart;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class S3MultipartUploadServiceTest {
    @Test
    void completesTheGivenSessionAndReturnsTheCreatedVersion() {
        var service = new S3MultipartUploadService("test-bucket", "ap-southeast-1");
        var client = mock(S3Client.class, withSettings().mockMaker(MockMakers.PROXY));
        var builder = mock(S3ClientBuilder.class, withSettings().mockMaker(MockMakers.PROXY).defaultAnswer(RETURNS_SELF));
        when(builder.build()).thenReturn(client);
        when(client.completeMultipartUpload(any(CompleteMultipartUploadRequest.class)))
                .thenReturn(CompleteMultipartUploadResponse.builder().versionId("completed-version").build());
        var parts = List.of(
                CompletedPart.builder().partNumber(1).eTag("\"first\"").build(),
                CompletedPart.builder().partNumber(2).eTag("\"second\"").build());

        try (var factory = mockStatic(S3Client.class)) {
            factory.when(S3Client::builder).thenReturn(builder);
            assertEquals("completed-version", service.complete("uploads/video.mp4", "test-upload", 9_000_000L, parts));
        }

        var captor = ArgumentCaptor.forClass(CompleteMultipartUploadRequest.class);
        verify(client).completeMultipartUpload(captor.capture());
        var request = captor.getValue();
        assertEquals("test-bucket", request.bucket());
        assertEquals("uploads/video.mp4", request.key());
        assertEquals("test-upload", request.uploadId());
        assertEquals(9_000_000L, request.mpuObjectSize());
        assertEquals(parts, request.multipartUpload().parts());
    }
}
