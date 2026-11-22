package com.mycloud.backend.files.dto;

import java.time.Instant;
import java.util.UUID;

public record UploadRequestResponse(UUID fileId, String uploadUrl, Instant expiresAt) {
}
