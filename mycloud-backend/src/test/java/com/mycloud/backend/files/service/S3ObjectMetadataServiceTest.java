package com.mycloud.backend.files.service;

import com.mycloud.backend.files.exception.UploadVerificationException;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class S3ObjectMetadataServiceTest {
    @Test
    void readsMetadataOfTheRequestedObjectVersion() {
        var service = new S3ObjectMetadataService("test-bucket", "ap-southeast-1");
        var client = mock(S3Client.class, withSettings().mockMaker(MockMakers.PROXY));
        var builder = mock(S3ClientBuilder.class, withSettings().mockMaker(MockMakers.PROXY).defaultAnswer(RETURNS_SELF));
        when(builder.build()).thenReturn(client);
        var request = HeadObjectRequest.builder().bucket("test-bucket").key("uploaded.txt")
                .versionId("completed-version").build();
        when(client.headObject(request)).thenReturn(HeadObjectResponse.builder().contentLength(7L).build());

        try (var factory = mockStatic(S3Client.class)) {
            factory.when(S3Client::builder).thenReturn(builder);
            assertEquals(7L, service.headObject("uploaded.txt", "completed-version").orElseThrow().contentLength());
        }
    }

    @Test
    void distinguishesS3MissingObjectFromAccessDenied() {
        var service = new S3ObjectMetadataService("test-bucket", "ap-southeast-1");
        var request = HeadObjectRequest.builder().bucket("test-bucket").key("uploaded.txt").build();
        var client = mock(S3Client.class, withSettings().mockMaker(MockMakers.PROXY));
        var builder = mock(S3ClientBuilder.class, withSettings().mockMaker(MockMakers.PROXY).defaultAnswer(RETURNS_SELF));
        var accessDenied = S3Exception.builder().statusCode(403).build();
        when(builder.build()).thenReturn(client);
        when(client.headObject(request)).thenThrow(S3Exception.builder().statusCode(404).build(), accessDenied);

        try (var factory = mockStatic(S3Client.class)) {
            factory.when(S3Client::builder).thenReturn(builder);
            assertEquals(java.util.Optional.empty(), service.headObject("uploaded.txt"));
            var exception = assertThrows(UploadVerificationException.class,
                    () -> service.headObject("uploaded.txt"));
            assertSame(accessDenied, exception.getCause());
        }
    }
}
