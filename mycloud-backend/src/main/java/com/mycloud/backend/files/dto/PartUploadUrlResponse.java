package com.mycloud.backend.files.dto;

import java.time.Instant;

public record PartUploadUrlResponse(String uploadUrl, Instant expiresAt) {
}
