package com.mycloud.backend.files.controller;

import com.jayway.jsonpath.JsonPath;
import com.mycloud.backend.auth.service.JwtService;
import com.mycloud.backend.files.entity.FileMetadata;
import com.mycloud.backend.files.entity.FileStatus;
import com.mycloud.backend.files.repository.FileRepository;
import com.mycloud.backend.files.service.S3MultipartUploadService;
import com.mycloud.backend.files.service.S3ObjectMetadataService;
import com.mycloud.backend.files.service.S3UploadUrlService;
import com.mycloud.backend.users.entity.User;
import com.mycloud.backend.users.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;

import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

import java.net.URI;
import java.util.Base64;
import java.util.HexFormat;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FileControllerTest {
    private static final String PART_UPLOAD_URL_PATH = "/api/files/{fileId}/parts/{partNumber}/upload-url";
    private static final String MULTIPART_COMPLETE_PATH = "/api/files/{fileId}/multipart-complete";
    private static final Instant PART_URL_EXPIRATION = Instant.parse("2030-01-01T00:05:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private FileRepository fileRepository;

    @Autowired
    private EntityManager entityManager;

    @TestBean(methodName = "testMultipartUploadService")
    private S3MultipartUploadService s3MultipartUploadService;

    @TestBean(methodName = "testUploadUrlService")
    private S3UploadUrlService s3UploadUrlService;

    @TestBean(methodName = "testObjectMetadataService")
    private S3ObjectMetadataService s3ObjectMetadataService;

    private String token;
    private TestMultipartUploadService multipartProbe;
    private TestUploadUrlService signingProbe;
    private TestObjectMetadataService metadataProbe;

    @BeforeEach
    void createOwner() {
        multipartProbe = (TestMultipartUploadService) s3MultipartUploadService;
        multipartProbe.initiationCount = 0;
        multipartProbe.completedParts = null;
        multipartProbe.completionCount = 0;
        multipartProbe.completionError = null;
        signingProbe = (TestUploadUrlService) s3UploadUrlService;
        signingProbe.partSigningCount = 0;
        metadataProbe = (TestObjectMetadataService) s3ObjectMetadataService;
        metadataProbe.response = null;
        metadataProbe.requestedVersion = null;
        UUID id = UUID.randomUUID();
        userRepository.save(new User(id, id + "@example.com", "Test", "Owner", "test-hash"));
        token = jwtService.createToken(id);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private UUID clientId = UUID.randomUUID();

    private ResultActions prepareSync(String digest, String previous) throws Exception {
        return perform(post("/api/files/sync-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"file":{"name":"notes.txt","sizeBytes":5,"contentType":"text/plain"},
                         "sha256":"%s","clientId":"%s"%s}
                        """.formatted(digest, clientId, previous)));
    }

    private ResultActions completeSync(String plan) throws Exception {
        return perform(post("/api/files/{id}/sync-complete/{attemptId}",
                (String) JsonPath.read(plan, "$.fileId"), (String) JsonPath.read(plan, "$.attemptId")));
    }

    private HeadObjectResponse version(String id, String digest) {
        return HeadObjectResponse.builder().versionId(id).contentLength(5L)
                .checksumSHA256(Base64.getEncoder().encodeToString(HexFormat.of().parseHex(digest))).build();
    }

    @Test
    void preservesVerifiedVersionUntilReplacementMatchesAndRejectsStaleWriter() throws Exception {
        String first = "a".repeat(64);
        String second = "b".repeat(64);
        String plan = prepareSync(first, "").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(plan, "$.fileId");
        metadataProbe.response = version("v1", first);
        completeSync(plan).andExpect(status().isNoContent());
        prepareSync(first, "").andExpect(jsonPath("$.unchanged").value(true));
        String base = ",\"previousFileId\":\"" + id + "\",\"previousSha256\":\"" + first + "\"";
        String replacement = prepareSync(second, base).andExpect(status().isOk())
                .andExpect(jsonPath("$.fileId").value(id)).andReturn().getResponse().getContentAsString();
        completeSync(replacement).andExpect(status().isConflict());
        perform(post("/api/files/{id}/complete", id)).andExpect(status().isConflict());
        FileMetadata stored = fileRepository.findById(UUID.fromString(id)).orElseThrow();
        assertEquals("v1", stored.getS3VersionId());
        assertEquals(first, stored.getSha256());
        assertEquals(FileStatus.READY, stored.getStatus());
        metadataProbe.response = version("v2", second);
        completeSync(replacement).andExpect(status().isNoContent());
        entityManager.clear();
        assertEquals("v2", fileRepository.findById(UUID.fromString(id)).orElseThrow().getS3VersionId());
        prepareSync("c".repeat(64), base).andExpect(status().isConflict());
    }

    @Test
    void restrictsSyncCompletionToOwnerAndValidAttempt() throws Exception {
        String plan = prepareSync("a".repeat(64), "").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(plan, "$.fileId");
        perform(post("/api/files/{id}/sync-complete/{attempt}", id, UUID.randomUUID()))
                .andExpect(status().isConflict());
        UUID other = UUID.randomUUID();
        userRepository.save(new User(other, other + "@example.com", "Other", "Owner", "test-hash"));
        token = jwtService.createToken(other);
        completeSync(plan).andExpect(status().isForbidden());
    }

    @Test
    void onlyOriginalClientCanRestartChangedInterruptedFile() throws Exception {
        UUID original = clientId;
        String plan = prepareSync("a".repeat(64), "").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(plan, "$.fileId");
        clientId = UUID.randomUUID();
        prepareSync("b".repeat(64), "").andExpect(status().isConflict());
        clientId = original;
        String next = prepareSync("b".repeat(64), "").andExpect(jsonPath("$.fileId").value(id))
                .andReturn().getResponse().getContentAsString();
        completeSync(plan).andExpect(status().isConflict());
        metadataProbe.response = version("new", "b".repeat(64));
        completeSync(next).andExpect(status().isNoContent());
        completeSync(next).andExpect(status().isNoContent());
    }

    @Test
    void validatesDigestBeforeReservingName() throws Exception {
        prepareSync("bad", "").andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/files/sync-request")).andExpect(status().isUnauthorized());
    }

    @Test
    void initiatesMultipartUploadAndPersistsThePendingSession() throws Exception {
        String response = perform(post("/api/files/multipart-upload-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"video.mp4","sizeBytes":44040192,"contentType":"video/mp4"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.partSizeBytes").value(8 * 1024 * 1024))
                .andExpect(jsonPath("$.uploadId").doesNotExist())
                .andExpect(jsonPath("$.s3UploadId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String fileId = JsonPath.read(response, "$.fileId");

        entityManager.flush();
        entityManager.clear();
        FileMetadata stored = fileRepository.findById(UUID.fromString(fileId)).orElseThrow();
        String objectKey = "users/" + stored.getOwner().getId() + "/objects/" + fileId;
        assertEquals(FileStatus.PENDING, stored.getStatus());
        assertEquals("test-s3-upload-id", stored.getS3UploadId());
        assertEquals(objectKey, stored.getObjectKey());
        assertEquals(1, multipartProbe.initiationCount);
        assertEquals(objectKey, multipartProbe.initiatedObjectKey);
        assertEquals("video/mp4", multipartProbe.initiatedContentType);

        perform(post(PART_UPLOAD_URL_PATH, fileId, 6))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadUrl").value(
                        "https://s3.example.test/" + objectKey + "?uploadId=test-s3-upload-id&partNumber=6"))
                .andExpect(jsonPath("$.expiresAt").value(PART_URL_EXPIRATION.toString()));
        assertEquals(1, signingProbe.partSigningCount);
    }

    @Test
    void rejectsMultipartUploadWithoutBearerBeforeCallingS3() throws Exception {
        mockMvc.perform(post("/api/files/multipart-upload-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"video.mp4","sizeBytes":1,"contentType":"video/mp4"}
                                """))
                .andExpect(status().isUnauthorized());
        assertEquals(0, multipartProbe.initiationCount);
    }

    @Test
    void rejectsMultipartUploadWithInvalidSizeBeforeCallingS3() throws Exception {
        perform(post("/api/files/multipart-upload-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"video.mp4","sizeBytes":-1,"contentType":"video/mp4"}
                                """))
                .andExpect(status().isBadRequest());
        assertEquals(0, multipartProbe.initiationCount);
    }

    @Test
    void rejectsPartNumbersOutsideTheRangeBeforeSigning() throws Exception {
        String fileId = initiateMultipartUpload(42L * 1024 * 1024);
        perform(post(PART_UPLOAD_URL_PATH, fileId, 0)).andExpect(status().isBadRequest());
        perform(post(PART_UPLOAD_URL_PATH, fileId, -1)).andExpect(status().isBadRequest());
        perform(post(PART_UPLOAD_URL_PATH, fileId, 7)).andExpect(status().isBadRequest());
        assertEquals(0, signingProbe.partSigningCount);
    }

    @Test
    void allowsOnlyPartOneForAnEmptyFile() throws Exception {
        String fileId = initiateMultipartUpload(0);
        perform(post(PART_UPLOAD_URL_PATH, fileId, 2)).andExpect(status().isBadRequest());
        perform(post(PART_UPLOAD_URL_PATH, fileId, 1)).andExpect(status().isOk());
        assertEquals(1, signingProbe.partSigningCount);
    }

    @Test
    void deniesPartSigningForOtherUsersOrAnInactiveSession() throws Exception {
        String fileId = initiateMultipartUpload(1);
        UUID otherUserId = UUID.randomUUID();
        userRepository.save(new User(otherUserId, otherUserId + "@example.com", "Other", "User", "test-hash"));

        mockMvc.perform(post(PART_UPLOAD_URL_PATH, fileId, 1)
                        .header("Authorization", "Bearer " + jwtService.createToken(otherUserId)))
                .andExpect(status().isForbidden());

        FileMetadata file = fileRepository.findById(UUID.fromString(fileId)).orElseThrow();
        file.markFailed();
        perform(post(PART_UPLOAD_URL_PATH, fileId, 1)).andExpect(status().isConflict());
        assertEquals(0, signingProbe.partSigningCount);
    }

    @Test
    void refusesDownloadsForPendingFilesAndOtherOwners() throws Exception {
        String fileId = initiateMultipartUpload(7);
        perform(get("/api/files/{id}/download", fileId)).andExpect(status().isConflict());

        UUID otherId = UUID.randomUUID();
        userRepository.save(new User(otherId, otherId + "@example.com", "Other", "User", "test-hash"));
        mockMvc.perform(get("/api/files/{id}/download", fileId)
                        .header("Authorization", "Bearer " + jwtService.createToken(otherId)))
                .andExpect(status().isForbidden());
    }

    @Test
    void completesSortedPartsAndPersistsTheVerifiedVersionOnce() throws Exception {
        long sizeBytes = 9_000_000L;
        String fileId = initiateMultipartUpload(sizeBytes);
        metadataProbe.response = HeadObjectResponse.builder().versionId("completed-version").contentLength(sizeBytes).build();
        String parts = """
                {"parts":[{"partNumber":2,"etag":"second"},{"partNumber":1,"etag":"first"}]}
                """;

        perform(completeMultipartRequest(fileId, parts)).andExpect(status().isNoContent());
        perform(completeMultipartRequest(fileId, parts)).andExpect(status().isNoContent());

        assertEquals(1, multipartProbe.completionCount);
        assertEquals(List.of(
                CompletedPart.builder().partNumber(1).eTag("first").build(),
                CompletedPart.builder().partNumber(2).eTag("second").build()), multipartProbe.completedParts);
        assertEquals("completed-version", metadataProbe.requestedVersion);
        entityManager.flush();
        entityManager.clear();
        FileMetadata file = fileRepository.findById(UUID.fromString(fileId)).orElseThrow();
        assertEquals(FileStatus.READY, file.getStatus());
        assertEquals("completed-version", file.getS3VersionId());
    }

    @Test
    void rejectsInvalidPartsAndOtherOwnersBeforeCompletingOnS3() throws Exception {
        String fileId = initiateMultipartUpload(9_000_000L);
        perform(completeMultipartRequest(fileId, """
                {"parts":[{"partNumber":1,"etag":"first"},{"partNumber":1,"etag":"second"}]}
                """)).andExpect(status().isBadRequest());
        perform(completeMultipartRequest(fileId, """
                {"parts":[{"partNumber":1,"etag":" "},{"partNumber":2,"etag":"second"}]}
                """)).andExpect(status().isBadRequest());

        UUID otherId = UUID.randomUUID();
        userRepository.save(new User(otherId, otherId + "@example.com", "Other", "User", "test-hash"));
        mockMvc.perform(completeMultipartRequest(fileId, """
                        {"parts":[{"partNumber":1,"etag":"first"},{"partNumber":2,"etag":"second"}]}
                        """).header("Authorization", "Bearer " + jwtService.createToken(otherId)))
                .andExpect(status().isForbidden());
        assertEquals(0, multipartProbe.completionCount);
    }

    @Test
    void recoversAlreadyCompletedObjectOnlyAfterVerifyingItsSize() throws Exception {
        String fileId = initiateMultipartUpload(7);
        String parts = """
                {"parts":[{"partNumber":1,"etag":"first"}]}
                """;
        multipartProbe.completionError = S3Exception.builder().statusCode(404)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode("NoSuchUpload").build()).build();
        metadataProbe.response = HeadObjectResponse.builder().versionId("completed-version").contentLength(6L).build();

        perform(completeMultipartRequest(fileId, parts)).andExpect(status().isConflict());
        FileMetadata file = fileRepository.findById(UUID.fromString(fileId)).orElseThrow();
        assertEquals(FileStatus.PENDING, file.getStatus());

        metadataProbe.response = metadataProbe.response.toBuilder().contentLength(7L).build();
        perform(completeMultipartRequest(fileId, parts)).andExpect(status().isNoContent());
        assertEquals(FileStatus.READY, file.getStatus());
        assertEquals("completed-version", file.getS3VersionId());
    }

    private MockHttpServletRequestBuilder completeMultipartRequest(String fileId, String parts) {
        return post(MULTIPART_COMPLETE_PATH, fileId).contentType(MediaType.APPLICATION_JSON).content(parts);
    }

    private String initiateMultipartUpload(long sizeBytes) throws Exception {
        String response = perform(post("/api/files/multipart-upload-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"video.mp4","sizeBytes":%d,"contentType":"video/mp4"}
                                """.formatted(sizeBytes)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.fileId");
    }

    @Test
    void createsZeroByteFileAndListsItsMetadata() throws Exception {
        String name = "empty-" + UUID.randomUUID() + ".txt";
        String response = perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","sizeBytes":0,"contentType":"text/plain"}
                                """.formatted(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.path").value(name))
                .andExpect(jsonPath("$.sizeBytes").value(0))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        String id = JsonPath.read(response, "$.id");
        perform(get("/api/files"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(id)));

        perform(get("/api/files/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    void returnsNotFoundForUnknownId() throws Exception {
        perform(get("/api/files/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"message\":\"Tệp không tồn tại\"}"));
    }

    @Test
    void deletesMetadataAndRejectsRepeatedDelete() throws Exception {
        String name = "remove-" + UUID.randomUUID() + ".txt";
        String response = perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","sizeBytes":10,"contentType":"text/plain"}
                                """.formatted(name)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");

        perform(delete("/api/files/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"message\":\"Xoá tệp thành công\"}"));

        perform(get("/api/files/{id}", id))
                .andExpect(status().isNotFound());

        perform(delete("/api/files/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"message\":\"Tệp không tồn tại\"}"));
    }

    @Test
    void rejectsNegativeSizeWithoutAddingMetadata() throws Exception {
        String name = "invalid-" + UUID.randomUUID() + ".txt";
        perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"%s","sizeBytes":-1,"contentType":"text/plain"}
                                """.formatted(name)))
                .andExpect(status().isBadRequest());

        perform(get("/api/files"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(name))));
    }

    @Test
    void createsFileInNestedFolderAndListsOnlyDirectFiles() throws Exception {
        String rootName = "Ảnh-" + UUID.randomUUID();
        String rootJson = perform(post("/api/folders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(rootName)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String rootId = JsonPath.read(rootJson, "$.id");
        String childJson = perform(post("/api/folders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"2026\",\"parentId\":\"%s\"}".formatted(rootId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String childId = JsonPath.read(childJson, "$.id");

        String fileJson = perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"minh.png\",\"sizeBytes\":10,\"contentType\":\"image/png\",\"folderId\":\"%s\"}".formatted(childId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.folderId").value(childId))
                .andExpect(jsonPath("$.path").value(rootName + "/2026/minh.png"))
                .andReturn().getResponse().getContentAsString();
        String fileId = JsonPath.read(fileJson, "$.id");

        perform(get("/api/files"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(fileId))));
        perform(get("/api/files").param("folderId", childId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(fileId)));
        perform(get("/api/files").param("folderId", rootId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(fileId))));
        perform(get("/api/files/{id}", fileId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value(rootName + "/2026/minh.png"));
    }

    @Test
    void rejectsMissingFolderForCreateAndList() throws Exception {
        String folderId = UUID.randomUUID().toString();
        perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"a.txt\",\"sizeBytes\":1,\"contentType\":\"text/plain\",\"folderId\":\"%s\"}".formatted(folderId)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"message\":\"Thư mục chứa tệp không tồn tại\"}"));
        perform(get("/api/files").param("folderId", folderId))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsDuplicateFileNameInSameFolderIgnoringCase() throws Exception {
        String name = "minh-" + UUID.randomUUID() + ".png";
        String request = "{\"name\":\"%s\",\"sizeBytes\":1,\"contentType\":\"image/png\"}".formatted(name);
        perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated());
        perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.replace(name, name.toUpperCase(Locale.ROOT))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Tên đã tồn tại trong thư mục này"));
    }

    @Test
    void rejectsFileNameThatMatchesFolderInSameLocation() throws Exception {
        String name = "Trùng-" + UUID.randomUUID();
        perform(post("/api/folders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name)))
                .andExpect(status().isCreated());
        perform(post("/api/files")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\",\"sizeBytes\":1,\"contentType\":\"text/plain\"}".formatted(name.toLowerCase(Locale.ROOT))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Tên đã tồn tại trong thư mục này"));
    }

    private static TestMultipartUploadService testMultipartUploadService() {
        return new TestMultipartUploadService();
    }

    private static TestUploadUrlService testUploadUrlService() {
        return new TestUploadUrlService();
    }

    private static TestObjectMetadataService testObjectMetadataService() {
        return new TestObjectMetadataService();
    }

    private static class TestMultipartUploadService extends S3MultipartUploadService {
        private int initiationCount;
        private String initiatedObjectKey;
        private String initiatedContentType;
        private int completionCount;
        private List<CompletedPart> completedParts;
        private SdkException completionError;

        TestMultipartUploadService() {
            super("", "");
        }

        @Override
        public String initiate(String objectKey, String contentType) {
            initiationCount++;
            initiatedObjectKey = objectKey;
            initiatedContentType = contentType;
            return "test-s3-upload-id";
        }

        @Override
        public String complete(String objectKey, String uploadId, long sizeBytes, List<CompletedPart> parts) {
            completionCount++;
            if (completionError != null) {
                throw completionError;
            }
            completedParts = parts;
            return "completed-version";
        }
    }

    private static class TestObjectMetadataService extends S3ObjectMetadataService {
        private HeadObjectResponse response;
        private String requestedVersion;

        TestObjectMetadataService() {
            super("", "");
        }

        @Override
        public Optional<HeadObjectResponse> headWithChecksum(String key) {
            return Optional.ofNullable(response);
        }

        @Override
        public Optional<HeadObjectResponse> headObject(String key, String versionId) {
            requestedVersion = versionId;
            return Optional.ofNullable(response);
        }
    }

    private static class TestUploadUrlService extends S3UploadUrlService {
        private int partSigningCount;

        TestUploadUrlService() {
            super("", "");
        }

        @Override
        public PresignedPutObjectRequest presign(String key, String checksum) {
            URI url = URI.create("https://s3.example.test/" + key);
            return PresignedPutObjectRequest.builder()
                    .expiration(PART_URL_EXPIRATION)
                    .isBrowserExecutable(false)
                    .signedHeaders(Map.of("x-amz-checksum-sha256", List.of(checksum)))
                    .httpRequest(SdkHttpRequest.builder().uri(url).method(SdkHttpMethod.PUT).build())
                    .build();
        }

        @Override
        public PresignedUploadPartRequest presignPart(String objectKey, String uploadId, int partNumber) {
            partSigningCount++;
            URI url = URI.create("https://s3.example.test/" + objectKey + "?uploadId=" + uploadId + "&partNumber=" + partNumber);
            return PresignedUploadPartRequest.builder()
                    .expiration(PART_URL_EXPIRATION)
                    .isBrowserExecutable(false)
                    .signedHeaders(Map.of("host", List.of(url.getHost())))
                    .httpRequest(SdkHttpRequest.builder().uri(url).method(SdkHttpMethod.PUT).build())
                    .build();
        }
    }
}
