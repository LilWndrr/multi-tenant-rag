package com.example.api.admin;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

// Login of the admin app: the admin token once, then a cookie that scripts in the page can't read.
@RestController
@RequestMapping(AdminSessionController.PATH)
@ConditionalOnWebApplication   // like the filters: without a web server there is no admin token
public class AdminSessionController {

    static final String PATH = "/admin/session";
    static final String COOKIE = "rag_admin";

    private final AdminSessions sessions;

    public AdminSessionController(AdminSessions sessions) {
        this.sessions = sessions;
    }

    @PostMapping
    public ResponseEntity<Void> login(@RequestBody LoginRequest request) {
        if (!sessions.isToken(request.token())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return withCookie(sessions.create(), AdminSessions.LIFETIME);
    }

    // the filter has answered 401 if there is no session
    @GetMapping
    public ResponseEntity<Void> loggedIn() {
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> logout() {
        return withCookie("", Duration.ZERO);
    }

    // Secure: only over https, or http on this computer, which browsers treat as safe
    private static ResponseEntity<Void> withCookie(String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE, value).path("/admin").maxAge(maxAge)
                .httpOnly(true).secure(true).sameSite("Strict").build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }
}
