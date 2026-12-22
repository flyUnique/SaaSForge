package io.saasforge.app.auth.client;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

public final class ClientRequestOrigin {

    private ClientRequestOrigin() {
    }

    public static String resolve(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String origin = trimToNull(request.getHeader("Origin"));
        if (origin != null) {
            return origin;
        }
        return originFromReferer(request.getHeader("Referer"));
    }

    private static String originFromReferer(String referer) {
        String value = trimToNull(referer);
        if (value == null) {
            return null;
        }
        try {
            URI uri = new URI(value);
            String scheme = trimToNull(uri.getScheme());
            String host = trimToNull(uri.getHost());
            if (scheme == null || host == null || !isHttpScheme(scheme)) {
                return null;
            }
            StringBuilder origin = new StringBuilder()
                    .append(scheme.toLowerCase(Locale.ROOT))
                    .append("://")
                    .append(normalizeHost(host));
            if (uri.getPort() >= 0) {
                origin.append(':').append(uri.getPort());
            }
            return origin.toString();
        } catch (URISyntaxException exception) {
            return null;
        }
    }

    private static boolean isHttpScheme(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private static String normalizeHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.indexOf(':') >= 0 && !normalized.startsWith("[") && !normalized.endsWith("]")) {
            return '[' + normalized + ']';
        }
        return normalized;
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
