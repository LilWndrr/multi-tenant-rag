package com.example.api.admin;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

// The admin token, and the sessions of the admin app (docs/decisions.md, Task 48). A session is a cookie holding its
// own end time, signed with the admin token: nothing is stored on the server, and a new token ends every session.
public class AdminSessions {

    public static final Duration LIFETIME = Duration.ofHours(8);

    private final byte[] token;
    private final Clock clock;

    public AdminSessions(String token, Clock clock) {
        if (token == null || token.isBlank()) {
            // fail fast: no token configured = app refuses to start
            throw new IllegalStateException("rag.admin.token (ADMIN_TOKEN) must be set");
        }
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    boolean isToken(String given) {
        return given != null && same(token, given.getBytes(StandardCharsets.UTF_8));
    }

    String create() {
        String end = Long.toString(clock.instant().plus(LIFETIME).getEpochSecond());
        return end + "." + signature(end);
    }

    boolean isValid(String session) {
        int dot = session == null ? -1 : session.indexOf('.');
        if (dot < 0) {
            return false;
        }
        String end = session.substring(0, dot);
        // the signature first: only what we signed is read as a number
        return same(signature(end).getBytes(StandardCharsets.UTF_8), session.substring(dot + 1).getBytes(StandardCharsets.UTF_8))
                && clock.instant().getEpochSecond() < Long.parseLong(end);
    }

    private String signature(String end) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("admin-session:" + end).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("signing failed", e);
        }
    }

    // takes the same time wherever the first difference is
    private static boolean same(byte[] a, byte[] b) {
        return MessageDigest.isEqual(a, b);
    }
}
