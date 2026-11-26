package com.mycloud.backend.auth.config;

import com.mycloud.backend.auth.security.JsonSecurityErrorHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.util.WebUtils;

import java.util.Set;
import java.util.regex.Pattern;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    public static final String ACCESS_COOKIE = "MYCLOUD_ACCESS_TOKEN";
    private static final Set<String> COOKIE_GET_PATHS = Set.of("/api/users/me", "/api/files", "/api/folders");
    private static final Pattern COOKIE_BREADCRUMB_PATH = Pattern.compile("/api/folders/[^/]+/breadcrumbs");

    @Bean
    public CookieCsrfTokenRepository csrfTokens() {
        var csrfTokens = new CookieCsrfTokenRepository();
        csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));
        return csrfTokens;
    }

    @Bean
    public SecurityFilterChain browserLoginSecurityFilterChain(HttpSecurity http, CookieCsrfTokenRepository csrfTokens) throws Exception {
        return http
                .securityMatcher("/api/auth/web/login", "/api/auth/web/csrf")
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .build();
    }

    @Bean
    public SecurityFilterChain privateApiSecurityFilterChain(HttpSecurity http, JsonSecurityErrorHandler errors,
                                                            CookieCsrfTokenRepository csrfTokens) throws Exception {
        var bearerHeaders = new DefaultBearerTokenResolver();
        var browserWriteCsrf = new CsrfFilter(csrfTokens);
        browserWriteCsrf.setRequireCsrfProtectionMatcher(this::isBrowserFolderCreate);
        browserWriteCsrf.setAccessDeniedHandler(errors);
        return http
                .securityMatcher("/api/users/**", "/api/files/**", "/api/folders/**")
                // Resource Server exempts resolved bearer tokens from the CSRF DSL, including our cookie JWT.
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterAt(browserWriteCsrf, CsrfFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .authorizeHttpRequests(authorize ->
                        authorize.anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(request -> resolveAccessToken(request, bearerHeaders))
                        .jwt(jwt -> {})
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .build();
    }

    private String resolveAccessToken(HttpServletRequest request, DefaultBearerTokenResolver bearerHeaders) {
        String bearer = bearerHeaders.resolve(request);
        String path = apiPath(request);
        boolean dashboardRead = HttpMethod.GET.matches(request.getMethod())
                && (COOKIE_GET_PATHS.contains(path) || COOKIE_BREADCRUMB_PATH.matcher(path).matches());
        if (bearer != null || (!dashboardRead && !isBrowserFolderCreate(request))) {
            return bearer;
        }
        var cookie = WebUtils.getCookie(request, ACCESS_COOKIE);
        return cookie == null ? null : cookie.getValue();
    }

    private boolean isBrowserFolderCreate(HttpServletRequest request) {
        return HttpMethod.POST.matches(request.getMethod())
                && "/api/folders".equals(apiPath(request))
                && request.getHeader(HttpHeaders.AUTHORIZATION) == null
                && WebUtils.getCookie(request, ACCESS_COOKIE) != null;
    }

    private String apiPath(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
