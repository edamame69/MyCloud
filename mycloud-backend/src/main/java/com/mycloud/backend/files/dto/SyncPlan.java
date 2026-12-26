package com.mycloud.backend.files.dto;

import java.util.UUID;

public record SyncPlan(UUID fileId, UUID attemptId, String uploadUrl, boolean unchanged) {}
