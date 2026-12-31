package com.example.api.limit;

import com.example.api.apiKey.ApiKeyType;
import com.example.api.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;

// Runs after ApiKeyAuthFilter, so every request here has a valid key. Too many get a 429 with Retry-After before
// anything is searched or a model is called (docs/decisions.md, Task 45).
public class RateLimitFilter extends OncePerRequestFilter {

    // requests a minute
    public record Limits(int visitorChat, int keyChat, int keyOther) {}

    // matched the way Spring finds the controller, so "/v1/chat;x" counts as chat too
    private static final PathPattern CHAT = PathPatternParser.defaultInstance.parse("/v1/chat");

    private final RateLimiter limiter;
    private final TenantContext tenantContext;
    private final Limits limits;

    public RateLimitFilter(RateLimiter limiter, TenantContext tenantContext, Limits limits) {
        this.limiter = limiter;
        this.tenantContext = tenantContext;
        this.limits = limits;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Duration wait = waitFor(request);
        if (wait.isPositive()) {
            // rounded up: a client that waits exactly this long must find a token
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(wait.plusNanos(999_999_999).toSeconds()));
            // without this the browser hides Retry-After from the widget
            response.setHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER);
            response.sendError(HttpStatus.TOO_MANY_REQUESTS.value());
            return;
        }
        chain.doFilter(request, response);
    }

    private Duration waitFor(HttpServletRequest request) {
        String key = tenantContext.getApiKeyId().toString();
        if (!CHAT.matches(ServletRequestPathUtils.parse(request).pathWithinApplication())) {
            return limiter.take("rate:other:" + key, limits.keyOther());
        }
        // The visitor first: one who is over the limit must not use up the key's share for everyone else.
        // Only for public keys: a secret key's requests all come from the client's own server.
        if (tenantContext.getApiKeyType() == ApiKeyType.PUBLIC) {
            Duration wait = limiter.take("rate:visitor:" + key + ":" + visitor(request.getRemoteAddr()),
                    limits.visitorChat());
            if (wait.isPositive()) {
                return wait;
            }
        }
        return limiter.take("rate:chat:" + key, limits.keyChat());
    }

    // The connection's own address; X-Forwarded-For is ignored, since anyone can write it. One IPv6 line has more
    // addresses than could ever be counted, so its first half (the /64 network) stands for the visitor.
    static String visitor(String address) {
        try {
            byte[] bytes = InetAddress.getByName(address.replaceFirst("%.*", "")).getAddress();
            return bytes.length == 4 ? address
                    : InetAddress.getByAddress(Arrays.copyOf(Arrays.copyOf(bytes, 8), 16)).getHostAddress();
        } catch (UnknownHostException e) {
            return address;
        }
    }
}
