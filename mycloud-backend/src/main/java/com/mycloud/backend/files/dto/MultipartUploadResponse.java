package com.mycloud.backend.files.dto;

import java.util.UUID;

public record MultipartUploadResponse(UUID fileId, long partSizeBytes) {
}
