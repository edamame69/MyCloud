package com.mycloud.backend.auth.controller;

import com.mycloud.backend.auth.config.SecurityConfig;
import com.mycloud.backend.auth.dto.AuthMessageResponse;
import com.mycloud.backend.auth.dto.LoginRequest;
import com.mycloud.backend.auth.dto.LoginResponse;
import com.mycloud.backend.auth.dto.RegisterRequest;
import com.mycloud.backend.auth.service.AuthService;
import com.mycloud.backend.auth.service.JwtService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthMessageResponse> register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request.email(), request.firstName(), request.lastName(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new AuthMessageResponse("Tạo tài khoản thành công"));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginResponse response = authService.login(request.email(), request.password());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @GetMapping("/web/csrf")
    public ResponseEntity<CsrfToken> csrf(CsrfToken token) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(token);
    }

    @PostMapping("/web/login")
    public ResponseEntity<AuthMessageResponse> loginForBrowser(@Valid @RequestBody LoginRequest request) {
        String token = authService.issueBrowserToken(request.email(), request.password());
        ResponseCookie cookie = accessCookie(token, "/api", JwtService.LIFETIME_SECONDS);
        ResponseCookie expiredLegacyCookie = accessCookie("", "/api/users/me", 0);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString(), expiredLegacyCookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AuthMessageResponse("Thành công"));
    }

    private ResponseCookie accessCookie(String token, String path, long maxAge) {
        return ResponseCookie.from(SecurityConfig.ACCESS_COOKIE, token)
                .httpOnly(true)
                .maxAge(maxAge)
                .path(path)
                .sameSite("Strict")
                .secure(true)
                .build();
    }
}
