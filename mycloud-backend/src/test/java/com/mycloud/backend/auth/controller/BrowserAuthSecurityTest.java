package com.mycloud.backend.auth.controller;

import com.jayway.jsonpath.JsonPath;
import com.mycloud.backend.auth.config.JwtConfig;
import com.mycloud.backend.auth.config.SecurityConfig;
import com.mycloud.backend.auth.exception.InvalidCredentialsException;
import com.mycloud.backend.auth.security.JsonSecurityErrorHandler;
import com.mycloud.backend.auth.service.AuthService;
import com.mycloud.backend.auth.service.JwtService;
import com.mycloud.backend.files.controller.FileController;
import com.mycloud.backend.files.service.FileService;
import com.mycloud.backend.folders.controller.FolderController;
import com.mycloud.backend.folders.entity.Folder;
import com.mycloud.backend.folders.service.FolderService;
import com.mycloud.backend.users.controller.UserController;
import com.mycloud.backend.users.dto.UserResponse;
import com.mycloud.backend.users.entity.User;
import com.mycloud.backend.users.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, UserController.class, FileController.class, FolderController.class}, properties =
        "mycloud.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@Import({SecurityConfig.class, JwtConfig.class, JsonSecurityErrorHandler.class})
class BrowserAuthSecurityTest {
    private static final String CREDENTIALS = """
            {"email":"demo@example.com","password":"sample-password"}
            """;
    @Autowired private MockMvc mvc;
    @Autowired private JwtEncoder encoder;
    @MockitoBean private AuthService authService;
    @MockitoBean private UserService userService;
    @MockitoBean private FileService fileService;
    @MockitoBean private FolderService folderService;

    @Test
    void acceptsCookieOnlyForDashboardReads() throws Exception {
        UUID id = UUID.randomUUID();
        String token = new JwtService(encoder, Clock.systemUTC()).createToken(id);
        var cookie = new Cookie(SecurityConfig.ACCESS_COOKIE, token);
        when(userService.getCurrentUser(id)).thenReturn(new UserResponse(id, "demo@example.com", "Demo", "User"));

        mvc.perform(get("/api/users/me").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/files").cookie(cookie)).andExpect(status().isOk());
        mvc.perform(get("/api/folders").cookie(cookie)).andExpect(status().isOk());
        mvc.perform(get("/api/files/" + UUID.randomUUID()).cookie(cookie)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/files").cookie(cookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void usesCookieForDownloadWithoutCachingItsSignedUrl() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        String token = new JwtService(encoder, Clock.systemUTC()).createToken(ownerId);
        String url = "https://s3.example.test/document.txt";
        when(fileService.requestDownload(eq(fileId), argThat(jwt -> ownerId.toString().equals(jwt.getSubject()))))
                .thenReturn(url);

        String path = "/api/files/" + fileId + "/download";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).cookie(new Cookie(SecurityConfig.ACCESS_COOKIE, token)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.downloadUrl").value(url));
        mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    @Test
    void requiresCsrfForCookieFolderCreationButAcceptsBearerWithoutIt() throws Exception {
        UUID id = UUID.randomUUID();
        String token = new JwtService(encoder, Clock.systemUTC()).createToken(id);
        var accessCookie = new Cookie(SecurityConfig.ACCESS_COOKIE, token);
        var owner = new User(id, "demo@example.com", "Demo", "User", "test-hash");
        var folder = new Folder(UUID.randomUUID(), "Tài liệu", null, owner);
        when(folderService.create(eq("Tài liệu"), isNull(), argThat(jwt -> id.toString().equals(jwt.getSubject()))))
                .thenReturn(folder);

        mvc.perform(folderCreate().cookie(accessCookie)).andExpect(status().isForbidden());
        mvc.perform(folderCreate().cookie(accessCookie).header("Authorization", "Basic unused"))
                .andExpect(status().isUnauthorized());
        mvc.perform(withCsrf(folderCreate().cookie(accessCookie)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(folder.getId().toString()));
        mvc.perform(folderCreate().cookie(accessCookie).header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @CsvSource({
            "/api/files/multipart-upload-request, 201",
            "/api/files/00000000-0000-0000-0000-000000000001/parts/1/upload-url, 200",
            "/api/files/00000000-0000-0000-0000-000000000001/multipart-complete, 204"
    })
    void allowsCookieMultipartWritesOnlyWithCsrf(String path, int expectedStatus) throws Exception {
        String token = new JwtService(encoder, Clock.systemUTC()).createToken(UUID.randomUUID());
        var accessCookie = new Cookie(SecurityConfig.ACCESS_COOKIE, token);
        mvc.perform(multipartPost(path)).andExpect(status().isUnauthorized());
        mvc.perform(multipartPost(path).cookie(accessCookie)).andExpect(status().isForbidden());
        mvc.perform(withCsrf(multipartPost(path).cookie(accessCookie))).andExpect(status().is(expectedStatus));
        mvc.perform(multipartPost(path).cookie(accessCookie).header("Authorization", "Bearer " + token))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void rejectsExpiredCookie() throws Exception {
        Clock earlier = Clock.fixed(Instant.now().minusSeconds(3600), ZoneOffset.UTC);
        String token = new JwtService(encoder, earlier).createToken(UUID.randomUUID());
        mvc.perform(get("/api/users/me").cookie(new Cookie(SecurityConfig.ACCESS_COOKIE, token)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void browserLoginRequiresTheCsrfCookieAndHeader() throws Exception {
        mvc.perform(post("/api/auth/web/login")).andExpect(status().isForbidden());
        mvc.perform(webLoginWithCsrf()).andExpect(status().isBadRequest());
    }

    @Test
    void loginIssuesAnHttpOnlyCookieThatAuthenticatesTheProfileRequest() throws Exception {
        UUID id = UUID.randomUUID();
        String token = new JwtService(encoder, Clock.systemUTC()).createToken(id);
        when(authService.issueBrowserToken("demo@example.com", "sample-password")).thenReturn(token);
        when(userService.getCurrentUser(id)).thenReturn(new UserResponse(id, "demo@example.com", "Demo", "User"));

        String name = SecurityConfig.ACCESS_COOKIE;
        var response = mvc.perform(webLoginWithCsrf().contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(cookie().value(name, token))
                .andExpect(cookie().httpOnly(name, true))
                .andExpect(cookie().secure(name, true))
                .andExpect(cookie().maxAge(name, (int) JwtService.LIFETIME_SECONDS))
                .andExpect(cookie().path(name, "/api"))
                .andExpect(cookie().attribute(name, "SameSite", "Strict"))
                .andExpect(header().stringValues("Set-Cookie", hasItem(containsString("Path=/api/users/me; Max-Age=0"))))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn().getResponse();
        mvc.perform(get("/api/users/me").secure(true).cookie(response.getCookie(name)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
    }

    @Test
    void invalidCredentialsReturn401WithoutAnAccessCookie() throws Exception {
        when(authService.issueBrowserToken("demo@example.com", "sample-password"))
                .thenThrow(new InvalidCredentialsException());
        mvc.perform(webLoginWithCsrf().contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist(SecurityConfig.ACCESS_COOKIE));
    }

    private MockHttpServletRequestBuilder webLoginWithCsrf() throws Exception {
        return withCsrf(post("/api/auth/web/login"));
    }

    private MockHttpServletRequestBuilder folderCreate() {
        return post("/api/folders").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Tài liệu\"}");
    }

    private MockHttpServletRequestBuilder multipartPost(String path) {
        var request = post(path).contentType(MediaType.APPLICATION_JSON);
        if (path.endsWith("multipart-upload-request")) {
            request.content("{\"name\":\"a.txt\",\"sizeBytes\":1,\"contentType\":\"text/plain\"}");
        } else if (path.endsWith("multipart-complete")) {
            request.content("{\"parts\":[{\"partNumber\":1,\"etag\":\"sample\"}]}");
        }
        return request;
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) throws Exception {
        var csrf = mvc.perform(get("/api/auth/web/csrf")).andExpect(status().isOk())
                .andReturn().getResponse();
        String body = csrf.getContentAsString();
        String header = JsonPath.read(body, "$.headerName");
        String token = JsonPath.read(body, "$.token");

        return request.secure(true).cookie(csrf.getCookie("XSRF-TOKEN")).header(header, token);
    }
}
