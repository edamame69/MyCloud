package com.mycloud.backend.files.service;

import com.mycloud.backend.common.exception.ItemAccessDeniedException;
import com.mycloud.backend.common.exception.ItemNameConflictException;
import com.mycloud.backend.files.dto.CreateFileRequest;
import com.mycloud.backend.files.dto.SyncPlan;
import com.mycloud.backend.files.dto.SyncRequest;
import com.mycloud.backend.files.entity.FileMetadata;
import com.mycloud.backend.files.entity.FileStatus;
import com.mycloud.backend.files.exception.FileFolderNotFoundException;
import com.mycloud.backend.files.exception.UploadVerificationException;
import com.mycloud.backend.files.repository.FileRepository;
import com.mycloud.backend.folders.entity.Folder;
import com.mycloud.backend.folders.repository.FolderRepository;
import com.mycloud.backend.users.entity.User;
import com.mycloud.backend.users.exception.InvalidSessionException;
import com.mycloud.backend.users.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class SyncService {
    private final FileRepository files;
    private final FolderRepository folders;
    private final UserRepository users;
    private final FileService fileService;
    private final S3UploadUrlService signer;
    private final S3ObjectMetadataService metadata;

    public SyncService(FileRepository files, FolderRepository folders, UserRepository users,
                       FileService fileService, S3UploadUrlService signer, S3ObjectMetadataService metadata) {
        this.files = files;
        this.folders = folders;
        this.users = users;
        this.fileService = fileService;
        this.signer = signer;
        this.metadata = metadata;
    }

    @Transactional
    public SyncPlan prepare(SyncRequest request, Jwt jwt) {
        CreateFileRequest input = request.file();
        UUID ownerId = UUID.fromString(jwt.getSubject());
        // Serialize name reservation for concurrent clients, including at the root.
        User owner = users.findForUpdateById(ownerId).orElseThrow(InvalidSessionException::new);
        Folder parent = null;
        if (input.folderId() != null) {
            parent = folders.findById(input.folderId()).orElseThrow(FileFolderNotFoundException::new);
            if (!parent.getOwner().getId().equals(ownerId)) {
                throw new ItemAccessDeniedException();
            }
        }

        FileMetadata file = files.findByOwnerAndFolderAndNameIgnoreCase(owner, parent, input.name()).orElse(null);
        if (file == null) {
            if (request.previousFileId() != null || request.previousSha256() != null
                    || folders.existsByOwnerAndParentAndNameIgnoreCase(owner, parent, input.name())) {
                throw new ItemNameConflictException();
            }
            UUID id = UUID.randomUUID();
            Instant now = Instant.now();
            file = new FileMetadata(id, input.name(), now, now, input.sizeBytes(), input.contentType(), parent, owner);
            file.prepareUpload("users/" + ownerId + "/objects/" + id);
        } else {
            if (!file.getName().equals(input.name())) {
                throw new ItemNameConflictException();
            }
            if (file.getStatus() == FileStatus.READY && request.sha256().equals(file.getSha256())
                    && input.sizeBytes() == file.getSizeBytes()) {
                return new SyncPlan(file.getId(), null, null, true);
            }
            if (file.getStatus() == FileStatus.READY) {
                if (file.getSha256() == null || !file.getId().equals(request.previousFileId())
                        || !file.getSha256().equals(request.previousSha256())) {
                    throw new ItemNameConflictException();
                }
            } else if (file.getPendingSha256() == null || request.previousFileId() != null
                    || request.previousSha256() != null || file.getStatus() != FileStatus.UPLOADING) {
                throw new ItemNameConflictException();
            }
        }

        if (file.getPendingSha256() != null && !request.clientId().equals(file.getPendingClientId())) {
            throw new ItemNameConflictException();
        }
        // On restart the same installation can replace its unfinished plan.
        // The READY base was checked above. A new attempt invalidates stale callbacks.
        if (!request.sha256().equals(file.getPendingSha256())
                || !input.sizeBytes().equals(file.getPendingSizeBytes())) {
            file.stageSync(request.clientId(), request.sha256(), input.sizeBytes(), input.contentType());
            file = files.saveAndFlush(file);
        }
        String checksum = base64(request.sha256());
        String url = signer.presign(file.getObjectKey(), checksum).url().toString();
        return new SyncPlan(file.getId(), file.getSyncAttemptId(), url, false);
    }

    public void complete(UUID id, UUID attemptId, Jwt jwt) {
        FileMetadata file = fileService.findById(id, jwt);
        if (!attemptId.equals(file.getSyncAttemptId())) {
            throw new ItemNameConflictException();
        }
        if (file.getPendingSha256() == null && file.getStatus() == FileStatus.READY) {
            return;
        }
        if (file.getPendingSha256() == null ||
                (file.getStatus() != FileStatus.UPLOADING && file.getStatus() != FileStatus.READY)) {
            throw new ItemNameConflictException();
        }
        var head = metadata.headWithChecksum(file.getObjectKey()).orElseThrow(ItemNameConflictException::new);
        if (!file.getPendingSizeBytes().equals(head.contentLength())
                || !base64(file.getPendingSha256()).equals(head.checksumSHA256())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dung lượng hoặc SHA-256 không khớp");
        }
        String version = head.versionId();
        if (version == null || version.isBlank() || "null".equals(version)) {
            throw new UploadVerificationException("Missing object version", null);
        }
        // @Version rejects an outdated completion if another writer won the race.
        file.commitSync(version);
        files.saveAndFlush(file);
    }

    private String base64(String digest) {
        return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(digest));
    }
}
