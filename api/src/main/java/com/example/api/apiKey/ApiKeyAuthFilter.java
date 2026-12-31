package com.example.api.apiKey;

import com.example.api.helpers.ApiKeyGenerator;
import com.example.api.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;

// Every request under /v1 needs a key. A secret key (rk_) reaches all of it. A public key (pk_) can be read by any
// visitor of the client's website, so it only asks questions, and only from its allowed websites
// (docs/decisions.md, Task 43). Anything not listed here for a public key is refused.
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private static final String PREFIX = "Bearer ";
    private static final String CHAT = "/v1/chat";
    private static final String PREFLIGHT_SECONDS = "3600";

    private final ApiKeyRepository apiKeyRepository;
    private final TenantContext tenantContext;

    public ApiKeyAuthFilter(ApiKeyRepository apiKeyRepository, TenantContext tenantContext) {
        this.apiKeyRepository = apiKeyRepository;
        this.tenantContext = tenantContext;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (isChat(request) && CorsUtils.isPreFlightRequest(request)) {
            answerPreflight(response);
            return;
        }

        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        String key = header != null && header.startsWith(PREFIX) ? header.substring(PREFIX.length()).trim() : "";
        if (Arrays.stream(ApiKeyType.values()).noneMatch(type -> key.startsWith(type.keyPrefix()))) {
            unauthorized(response);
            return;
        }
        AuthenticatedKey authenticatedKey = apiKeyRepository.getApiKeyByHash(ApiKeyGenerator.hash(key)).orElse(null);
        if (authenticatedKey == null) {
            unauthorized(response);
            return;
        }
        if (authenticatedKey.type() == ApiKeyType.PUBLIC) {
            String origin = request.getHeader(HttpHeaders.ORIGIN);
            if (!isChat(request) || !request.getMethod().equals("POST")
                    || origin == null || !authenticatedKey.allowedOrigins().contains(origin)) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            // lets the page's script read the answer, and an error that comes later
            response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
            response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);
        }
        tenantContext.setTenantId(authenticatedKey.tenantId());
        tenantContext.setApiKeyId(authenticatedKey.apiKeyId());
        tenantContext.setApiKeyType(authenticatedKey.type());
        tenantContext.setLanguageProfile(authenticatedKey.languageProfile());
        chain.doFilter(request, response);
    }

    // The exact path: /v1/chat/ or /v1/chat;x is not it, so a public key gets a 403 there.
    private static boolean isChat(HttpServletRequest request) {
        return request.getRequestURI().equals(request.getContextPath() + CHAT);
    }

    // Before the question, the browser asks whether the page may send it. It doesn't send the key with that, so there
    // is no list of websites to check yet: any page may ask, and the question itself is checked.
    private static void answerPreflight(HttpServletResponse response) {
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*");
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "POST");
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Authorization, Content-Type");
        response.setHeader(HttpHeaders.ACCESS_CONTROL_MAX_AGE, PREFLIGHT_SECONDS);
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    private static void unauthorized(HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
    }
}
