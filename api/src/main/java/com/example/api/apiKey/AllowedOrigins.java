package com.example.api.apiKey;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The websites a public key works from. They are compared letter by letter with the browser's Origin header, so an
// address must be written exactly as a browser sends it; one that could never match is refused, not stored.
public final class AllowedOrigins {

    static final int MAX = 20;

    private static final Pattern ORIGIN = Pattern.compile(
            "(https?)://([a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*|\\[::1])(:([1-9][0-9]{0,4}))?");
    private static final List<String> THIS_COMPUTER = List.of("localhost", "127.0.0.1", "[::1]");

    private AllowedOrigins() {
    }

    /** the list to store: lower case, no duplicates */
    public static List<String> check(List<String> origins) {
        if (origins == null || origins.isEmpty()) {
            throw new InvalidOriginException("A public key needs at least one website in allowedOrigins");
        }
        if (origins.size() > MAX) {
            throw new InvalidOriginException("A public key can have at most " + MAX + " websites");
        }
        return origins.stream().map(AllowedOrigins::check).distinct().toList();
    }

    private static String check(String given) {
        String origin = given == null ? "" : given.strip().toLowerCase(Locale.ROOT);
        Matcher parts = ORIGIN.matcher(origin);
        if (origin.length() > 300 || !parts.matches()) {
            throw new InvalidOriginException(
                    "A website must look like https://example.com, without a path, a slash at the end or a *");
        }
        boolean https = parts.group(1).equals("https");
        if (!https && !THIS_COMPUTER.contains(parts.group(2))) {
            throw new InvalidOriginException("http is only allowed for localhost: use https");
        }
        if (parts.group(7) != null) {
            int port = Integer.parseInt(parts.group(7));
            if (port > 65_535) {
                throw new InvalidOriginException("The port must be between 1 and 65535");
            }
            if (port == (https ? 443 : 80)) {
                throw new InvalidOriginException("Leave out the port " + port + ": browsers don't send it");
            }
        }
        return origin;
    }

    public static class InvalidOriginException extends RuntimeException {
        InvalidOriginException(String message) {
            super(message);
        }
    }
}
