package com.mycloud.backend.files.service;

import com.mycloud.backend.common.exception.ItemAccessDeniedException;
import com.mycloud.backend.common.exception.ItemNameConflictException;
import com.mycloud.backend.files.dto.MultipartCompleteRequest;
import com.mycloud.backend.files.dto.MultipartUploadResponse;
import com.mycloud.backend.files.dto.PartUploadUrlResponse;
import com.mycloud.backend.files.dto.UploadRequestResponse;
import com.mycloud.backend.files.entity.FileMetadata;
import com.mycloud.backend.files.entity.FileStatus;
import com.mycloud.backend.files.exception.FileFolderNotFoundException;
import com.mycloud.backend.files.exception.FileMetadataNotFoundException;
import com.mycloud.backend.files.exception.UploadVerificationException;
import com.mycloud.backend.files.repository.FileRepository;
import com.mycloud.backend.folders.entity.Folder;
import com.mycloud.backend.folders.repository.FolderRepository;
import com.mycloud.backend.users.entity.User;
import com.mycloud.backend.users.exception.InvalidSessionException;
import com.mycloud.backend.users.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;

import java.io.File;
import java.time.Instant;
import java.util.*;

@Service
public class FileService {

    private final FileRepository fileRepository;
    private final FolderRepository folderRepository;
    private final UserService userService;
    private final S3UploadUrlService s3UploadUrlService;
    private final S3ObjectMetadataService s3ObjectMetadataService;
    private final S3DownloadUrlService s3DownloadUrlService;
    private final S3MultipartUploadService s3MultipartUploadService;

    public FileService(FileRepository fileRepository, FolderRepository folderRepository, UserService userService,
                       S3UploadUrlService s3UploadUrlService, S3ObjectMetadataService s3ObjectMetadataService,
                       S3DownloadUrlService s3DownloadUrlService, S3MultipartUploadService s3MultipartUploadService) {
        this.fileRepository = fileRepository;
        this.folderRepository = folderRepository;
        this.userService = userService;
        this.s3UploadUrlService = s3UploadUrlService;
        this.s3ObjectMetadataService = s3ObjectMetadataService;
        this.s3DownloadUrlService = s3DownloadUrlService;
        this.s3MultipartUploadService = s3MultipartUploadService;
    }

    public FileMetadata create(String name, long sizeBytes, String contentType, UUID folderId, Jwt jwt) {
        return fileRepository.save(newFile(name, sizeBytes, contentType, folderId, jwt));
    }

    public UploadRequestResponse requestUpload(String name, long sizeBytes, String contentType, UUID folderId, Jwt jwt) {
        FileMetadata file = newFile(name, sizeBytes, contentType, folderId, jwt);
        String objectKey = "users/" + file.getOwner().getId() + "/objects/" + file.getId();
        file.prepareUpload(objectKey);
        PresignedPutObjectRequest uploadUrl = s3UploadUrlService.presign(objectKey);
        fileRepository.save(file);
        return new UploadRequestResponse(file.getId(), uploadUrl.url().toString(), uploadUrl.expiration());
    }

    public MultipartUploadResponse multipartUpload(String name, long sizeBytes, String contentType, UUID folderId, Jwt jwt) {
        FileMetadata file = newFile(name, sizeBytes, contentType, folderId, jwt);
        long partSizeBytes = s3MultipartUploadService.partSizeBytes(file.getSizeBytes());
        String objectKey = "users/" + file.getOwner().getId() + "/objects/" + file.getId();
        String uploadId = s3MultipartUploadService.initiate(objectKey, file.getContentType());
        file.prepareMultipartUpload(objectKey, uploadId);
        try {
            fileRepository.save(file);
        } catch (RuntimeException saveError) {
            try {
                s3MultipartUploadService.abort(objectKey, uploadId);
            } catch (RuntimeException abortError) {
                saveError.addSuppressed(abortError);
            }
            throw saveError;
        }
        return new MultipartUploadResponse(file.getId(), partSizeBytes);
    }

    public PartUploadUrlResponse requestPartUploadUrl(UUID fileId, int partNumber, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        if ((file.getStatus() != FileStatus.UPLOADING && file.getStatus() != FileStatus.PENDING)
                || (file.getS3UploadId() == null || file.getS3UploadId().isBlank() || "null".equals(file.getS3UploadId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trạng thái không hợp lệ");
        }
        long partSizeBytes = s3MultipartUploadService.partSizeBytes(file.getSizeBytes());
        long totalParts = Math.max(1L, Math.ceilDiv(file.getSizeBytes(), partSizeBytes)); // Đặt mức tối thiểu là 1 vì  với tệp 0 byte ceilDiv trả về 0 nhưng MyCloud vẫn cho phép tải tệp rỗng về
        if (partNumber < 1 || partNumber > totalParts) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số thứ tự phần tải không hợp lệ");
        }
        PresignedUploadPartRequest uploadPartUrl = s3UploadUrlService.presignPart(file.getObjectKey(), file.getS3UploadId(), partNumber);
        return new PartUploadUrlResponse(uploadPartUrl.url().toString(), uploadPartUrl.expiration());
    }

    private List<MultipartCompleteRequest.Part> validateCompletedParts(
            FileMetadata file, List<MultipartCompleteRequest.Part> parts) {
        long partSizeBytes = s3MultipartUploadService.partSizeBytes(file.getSizeBytes());
        long totalParts = Math.max(1L, Math.ceilDiv(file.getSizeBytes(), partSizeBytes));
        if (parts.size() != totalParts) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số phần không khớp nhau");
        }
        Set<Integer> check = new HashSet<>();
        for (var part : parts) {
            int partNumber = part.partNumber();
            if (partNumber < 1 || partNumber > totalParts) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số thứ tự phần tải không hợp lệ");
            }
            if (!check.add(partNumber))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phần này đã bị trùng");
        }
        return parts.stream()
                .sorted(Comparator.comparingInt(MultipartCompleteRequest.Part::partNumber))
                .toList();
    }

    public void startUpload(UUID fileId, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        if (file.getStatus() == FileStatus.UPLOADING) {
            return;
        }
        if (file.getStatus() != FileStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Chỉ có thể bắt đầu upload khi file đang PENDING");
        }
        file.toUploading();
        fileRepository.save(file);
    }

    public void failUpload(UUID fileId, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        if (file.getPendingSha256() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Phiên đồng bộ đang chờ xác minh");
        }
        if (file.getStatus() == FileStatus.FAILED) {
            return;
        }
        if (file.getStatus() != FileStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trạng thái không hợp lệ");
        }
        file.markFailed();
        fileRepository.save(file);
    }

    public void completeUpload(UUID fileId, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        if (file.getPendingSha256() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tệp cần được xác minh bằng SHA-256");
        }
        if (file.getS3UploadId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tệp này cần được hoàn tất qua multipart");
        }
        if (file.getStatus() == FileStatus.READY)
            return;
        if (file.getStatus() != FileStatus.PENDING && file.getStatus() != FileStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "File chưa được chuẩn bị để upload");
        }
        markVerifiedReady(file, s3ObjectMetadataService.headObject(file.getObjectKey()));
    }

    public void completeMultipartUpload(UUID fileId, List<MultipartCompleteRequest.Part> parts, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        String uploadId = file.getS3UploadId();
        if (uploadId == null || uploadId.isBlank() || "null".equals(uploadId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tệp chưa có phiên tải multipart");
        }
        if (file.getStatus() == FileStatus.READY) {
            return;
        }
        if (file.getStatus() != FileStatus.PENDING && file.getStatus() != FileStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trạng thái không hợp lệ");
        }

        List<CompletedPart> completedParts = validateCompletedParts(file, parts).stream()
                .map(part -> CompletedPart.builder().partNumber(part.partNumber()).eTag(part.etag()).build())
                .toList();
        String key = file.getObjectKey();
        String versionId;
        try {
            versionId = s3MultipartUploadService.complete(key, uploadId, file.getSizeBytes(), completedParts);
        } catch (SdkException exception) {
            if (exception instanceof S3Exception s3 && s3.awsErrorDetails() != null) {
                String code = s3.awsErrorDetails().errorCode();
                if ("NoSuchUpload".equals(code)) {
                    // A retry can find a completed object at the key reserved for this file.
                    markVerifiedReady(file, s3ObjectMetadataService.headObject(key));
                    return;
                }
                if ("InvalidPart".equals(code) || "EntityTooSmall".equals(code) || "InvalidRequest".equals(code)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Các phần đã tải không khớp với tệp", exception);
                }
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Không thể hoàn tất tải tệp trên S3", exception);
        }
        requireVersionId(versionId);
        markVerifiedReady(file, s3ObjectMetadataService.headObject(key, versionId));
    }

    private void markVerifiedReady(FileMetadata file, Optional<HeadObjectResponse> maybeHead) {
        HeadObjectResponse head = maybeHead.orElseThrow(
                () -> new ResponseStatusException(HttpStatus.CONFLICT, "File chưa có trên S3")
        );
        if (!Objects.equals(head.contentLength(), file.getSizeBytes())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dung lượng File không khớp, vui lòng gửi lại");
        }
        String versionId = head.versionId();
        requireVersionId(versionId);
        file.markReady(versionId);
        fileRepository.save(file);
    }

    private void requireVersionId(String versionId) {
        if (versionId == null || versionId.isBlank() || "null".equals(versionId)) {
            throw new UploadVerificationException("S3 did not return a valid version ID", null);
        }
    }

    public String requestDownload(UUID fileId, Jwt jwt) {
        FileMetadata file = findById(fileId, jwt);
        if (file.getStatus() != FileStatus.READY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "File chưa được chuẩn bị để download");
        }
        String versionId = file.getS3VersionId();
        if (versionId == null || versionId.isBlank() || "null".equals(versionId)) {
            throw new UploadVerificationException("versionId không hợp lệ", null);
        }
        return s3DownloadUrlService.presign(file.getObjectKey(), versionId, file.getName());
    }

    private FileMetadata newFile(String name, long sizeBytes, String contentType, UUID folderId, Jwt jwt) {
        String subject = jwt.getSubject();
        UUID userId = UUID.fromString(subject);
        User user = userService.requireUser(userId);
        Folder folder = null;
        if (folderId != null) {
            folder = folderRepository.findById(folderId)
                    .orElseThrow(FileFolderNotFoundException::new);
            if (!folder.getOwner().getId().equals(userId)) {
                throw new ItemAccessDeniedException();
            }
        }
        if (fileRepository.existsByOwnerAndFolderAndNameIgnoreCase(user, folder, name)) {
            throw new ItemNameConflictException();
        }
        if (folderRepository.existsByOwnerAndParentAndNameIgnoreCase(user, folder, name)) {
            throw new ItemNameConflictException();
        }
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.now();
        Instant updatedAt = Instant.now();
        FileMetadata file = new FileMetadata(id, name, createdAt, updatedAt, sizeBytes, contentType, folder, user);
        return file;
    }

    public List<FileMetadata> findAll(UUID folderId, Jwt jwt) {
        String subject = jwt.getSubject();
        UUID userId = UUID.fromString(subject);
        User user = userService.requireUser(userId);
        Folder folder = null;
        if (folderId != null) {
            folder = folderRepository.findById(folderId)
                    .orElseThrow(FileFolderNotFoundException::new);
            if (!folder.getOwner().getId().equals(userId)) {
                throw new ItemAccessDeniedException();
            }
        }
        return fileRepository.findByOwnerAndFolder(user, folder);
    }

    public FileMetadata findById(UUID id, Jwt jwt) {
        String subject = jwt.getSubject();
        UUID userId = UUID.fromString(subject);
        userService.requireUser(userId);
        FileMetadata file = fileRepository.findById(id)
                .orElseThrow(FileMetadataNotFoundException::new);
        if (!file.getOwner().getId().equals(userId)) throw new ItemAccessDeniedException();
        return file;
    }

    public void delete(UUID id, Jwt jwt) {
        String subject = jwt.getSubject();
        UUID userId = UUID.fromString(subject);
        userService.requireUser(userId);
        FileMetadata file = fileRepository.findById(id)
                .orElseThrow(FileMetadataNotFoundException::new);
        if (!file.getOwner().getId().equals(userId)) throw new ItemAccessDeniedException();
        fileRepository.deleteById(id);
    }
}
