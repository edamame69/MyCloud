package com.mycloud.backend.files.controller;

import com.mycloud.backend.files.dto.SyncPlan;
import com.mycloud.backend.files.dto.SyncRequest;
import com.mycloud.backend.files.service.SyncService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/files")
public class SyncController {
    private final SyncService service;

    public SyncController(SyncService service) {
        this.service = service;
    }

    @PostMapping("/sync-request")
    public ResponseEntity<SyncPlan> prepare(@Valid @RequestBody SyncRequest request,
                                            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.prepare(request, jwt));
    }

    @PostMapping("/{id}/sync-complete/{attemptId}")
    public ResponseEntity<Void> complete(@PathVariable UUID id, @PathVariable UUID attemptId,
                                         @AuthenticationPrincipal Jwt jwt) {
        service.complete(id, attemptId, jwt);
        return ResponseEntity.noContent().build();
    }
}
