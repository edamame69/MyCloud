package com.mycloud.backend.files.service;

import com.mycloud.backend.common.exception.ItemAccessDeniedException;
import com.mycloud.backend.common.exception.ItemNameConflictException;
import com.mycloud.backend.files.dto.MultipartUploadResponse;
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
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

import java.io.File;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
        if (file.getStatus() == FileStatus.READY)
            return;
        if (file.getStatus() != FileStatus.PENDING && file.getStatus() != FileStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "File chưa được chuẩn bị để upload");
        }
        Optional<HeadObjectResponse> maybeHead = s3ObjectMetadataService.headObject(file.getObjectKey());
        HeadObjectResponse head = maybeHead.orElseThrow(
                () -> new ResponseStatusException(HttpStatus.CONFLICT, "File chưa có trên S3")
        );
        if (!head.contentLength().equals(file.getSizeBytes())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dung lượng File không khớp, vui lòng gửi lại");
        }
        String versionId = head.versionId();
        if (versionId == null || versionId.isBlank() || "null".equals(versionId)) {
            throw new UploadVerificationException("S3 did not return a valid version ID", null);
        }
        file.markReady(versionId);
        fileRepository.save(file);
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
        String downloadUrl = s3DownloadUrlService.presign(file.getObjectKey(), versionId);
        return downloadUrl;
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
