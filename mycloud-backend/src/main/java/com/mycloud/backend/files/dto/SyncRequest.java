package com.mycloud.backend.files.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

public record SyncRequest(
        @Valid @NotNull CreateFileRequest file,
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String sha256,
        @NotNull UUID clientId,
        UUID previousFileId,
        @Pattern(regexp = "[0-9a-f]{64}") String previousSha256
) {}
