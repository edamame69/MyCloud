package com.mycloud.backend.files.controller;

import com.mycloud.backend.auth.service.JwtService;
import com.mycloud.backend.files.entity.FileMetadata;
import com.mycloud.backend.files.entity.FileStatus;
import com.mycloud.backend.files.repository.FileRepository;
import com.mycloud.backend.files.service.S3ObjectMetadataService;
import com.mycloud.backend.users.entity.User;
import com.mycloud.backend.users.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class UploadStateConcurrencyTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FileRepository fileRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private S3ObjectMetadataService s3ObjectMetadataService;

    @Test
    void completionCannotReplaceAnUploadThatWasMarkedFailedWhileWaitingForS3() throws Exception {
        UUID ownerId = UUID.randomUUID();
        User owner = userRepository.save(new User(ownerId, ownerId + "@example.com", "Test", "Owner", "test-hash"));
        String token = jwtService.createToken(ownerId);
        UUID fileId = UUID.randomUUID();
        String objectKey = "users/" + ownerId + "/objects/" + fileId;
        Instant now = Instant.now();
        FileMetadata file = new FileMetadata(fileId, "test.txt", now, now, 8, "text/plain", null, owner);
        file.prepareUpload(objectKey);
        file.toUploading();
        fileRepository.save(file);

        var headStarted = new CountDownLatch(1);
        var allowHeadToFinish = new CountDownLatch(1);
        when(s3ObjectMetadataService.headObject(objectKey)).thenAnswer(call -> {
            headStarted.countDown();
            assertTrue(allowHeadToFinish.await(10, TimeUnit.SECONDS), "Timed out waiting for upload-failed");
            return Optional.of(HeadObjectResponse.builder().contentLength(8L).versionId("verified-version").build());
        });

        try (var executor = Executors.newSingleThreadExecutor()) {
            var completion = executor.submit(() -> mockMvc.perform(post("/api/files/{id}/complete", fileId)
                    .header("Authorization", "Bearer " + token)).andReturn());
            try {
                assertTrue(headStarted.await(5, TimeUnit.SECONDS), "Upload completion did not reach HeadObject");
                mockMvc.perform(post("/api/files/{id}/upload-failed", fileId)
                                .header("Authorization", "Bearer " + token))
                        .andExpect(status().isNoContent());
                assertEquals(FileStatus.FAILED, fileRepository.findById(fileId).orElseThrow().getStatus());
            } finally {
                allowHeadToFinish.countDown();
            }
            var response = completion.get(10, TimeUnit.SECONDS).getResponse();
            FileMetadata stored = fileRepository.findById(fileId).orElseThrow();
            assertAll(
                    () -> assertEquals(FileStatus.FAILED, stored.getStatus()),
                    () -> assertNull(stored.getS3VersionId()),
                    () -> assertEquals(409, response.getStatus())
            );
        } finally {
            fileRepository.deleteById(fileId);
            userRepository.deleteById(ownerId);
        }
    }
}
