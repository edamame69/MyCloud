package com.mycloud.backend.files.entity;

import com.mycloud.backend.folders.entity.Folder;
import com.mycloud.backend.users.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "files")
public class FileMetadata {

    @Id
    private UUID id;

    @Version
    @Column(name = "lock_version", nullable = false)
    private Long lockVersion;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private long sizeBytes;

    @Column(nullable = false)
    private String contentType;

    @Column(unique = true)
    private String objectKey;

    @Column(length = 1024)
    private String s3VersionId;

    @Column(columnDefinition = "text")
    private String s3UploadId;

    // A READY file keeps serving its pinned version while a replacement is staged.
    @Column(length = 64)
    private String sha256;

    private UUID syncAttemptId;
    private UUID pendingClientId;

    @Column(length = 64)
    private String pendingSha256;

    private Long pendingSizeBytes;
    private String pendingContentType;

    @Enumerated(EnumType.STRING)
    private FileStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "folder_id")
    private Folder folder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false, updatable = false)
    private User owner;

    protected FileMetadata() {
    }

    public FileMetadata(UUID id, String name, Instant createdAt, Instant updatedAt,
                        long sizeBytes, String contentType, Folder folder, User owner) {
        this.id = id;
        this.name = name;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.sizeBytes = sizeBytes;
        this.contentType = contentType;
        this.folder = folder;
        this.owner = Objects.requireNonNull(owner);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getContentType() {
        return contentType;
    }

    public Folder getFolder() {
        return folder;
    }

    public User getOwner() {
        return owner;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getS3VersionId() {
        return s3VersionId;
    }

    public String getS3UploadId() {
        return s3UploadId;
    }

    public FileStatus getStatus() {
        return status;
    }

    public void prepareUpload(String objectKey) {
        this.objectKey = Objects.requireNonNull(objectKey);
        this.status = FileStatus.PENDING;
    }

    public void prepareMultipartUpload(String objectKey, String uploadId) {
        Objects.requireNonNull(uploadId);
        prepareUpload(objectKey);
        this.s3UploadId = uploadId;
    }

    public void toUploading() {
        this.status = FileStatus.UPLOADING;
    }

    public void markFailed() {
        this.status = FileStatus.FAILED;
    }

    public String getSha256() {
        return sha256;
    }

    public UUID getSyncAttemptId() {
        return syncAttemptId;
    }

    public String getPendingSha256() {
        return pendingSha256;
    }

    public Long getPendingSizeBytes() {
        return pendingSizeBytes;
    }

    public UUID getPendingClientId() {
        return pendingClientId;
    }

    public void stageSync(UUID clientId, String digest, long size, String type) {
        pendingClientId = clientId;
        syncAttemptId = UUID.randomUUID();
        pendingSha256 = digest;
        pendingSizeBytes = size;
        pendingContentType = type;
        if (status == FileStatus.PENDING) {
            toUploading();
        }
    }

    public void commitSync(String versionId) {
        sha256 = pendingSha256;
        sizeBytes = pendingSizeBytes;
        contentType = pendingContentType;
        pendingClientId = null;
        pendingSha256 = null;
        pendingSizeBytes = null;
        pendingContentType = null;
        updatedAt = Instant.now();
        markReady(versionId);
    }

    public void markReady(String versionId) {
        this.s3VersionId = versionId;
        this.status = FileStatus.READY;
    }
}
