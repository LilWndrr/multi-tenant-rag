package com.example.api.admin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

import java.io.IOException;

// /admin/* is open to the admin token (scripts) and to a session of the admin app
public class AdminTokenFilter extends OncePerRequestFilter {

    // The app sends it with every request. Another website can't: a header of its own needs a preflight, and /admin
    // answers none. SameSite alone isn't enough, since every port of localhost counts as the same site.
    static final String APP_HEADER = "X-Admin-App";

    private static final String PREFIX = "Bearer ";

    private final AdminSessions sessions;

    public AdminTokenFilter(AdminSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!isLogin(request) && !hasToken(request) && !hasSession(request)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;                                            // stop: controller never runs
        }
        chain.doFilter(request, response);
    }

    // the exact address as it was sent: any other spelling needs the token
    private static boolean isLogin(HttpServletRequest request) {
        return request.getMethod().equals("POST") && request.getRequestURI().equals(AdminSessionController.PATH);
    }

    private boolean hasToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");   // e.g. "Bearer dev-admin-token"
        return header != null && header.startsWith(PREFIX) && sessions.isToken(header.substring(PREFIX.length()));
    }

    private boolean hasSession(HttpServletRequest request) {
        Cookie cookie = WebUtils.getCookie(request, AdminSessionController.COOKIE);
        return cookie != null && request.getHeader(APP_HEADER) != null && sessions.isValid(cookie.getValue());
    }
}
