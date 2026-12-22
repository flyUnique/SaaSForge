package io.saasforge.app.credential.oauth;

import io.saasforge.credential.core.oauth.model.OAuthProofs;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

final class OAuthBrowserResponses {
    private OAuthBrowserResponses() { }
    static HttpHeaders headers() {
        var headers = new HttpHeaders();
        headers.setCacheControl("no-store"); headers.set("Pragma", "no-cache");
        headers.set("Referrer-Policy", "no-referrer"); headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
        return headers;
    }
    static String initial(Long id) { return "__Host-credential-oauth-init-" + id; }
    static String candidate(Long id) { return "__Host-credential-oauth-callback-" + id; }
    static void set(HttpHeaders headers, String name, String value, Instant deadline, Instant now) {
        headers.add(HttpHeaders.SET_COOKIE, cookie(name, value, Math.max(0, Duration.between(now, deadline).toSeconds())));
    }
    static void clear(HttpHeaders headers, Long id) {
        headers.add(HttpHeaders.SET_COOKIE, cookie(initial(id), "", 0));
        headers.add(HttpHeaders.SET_COOKIE, cookie(candidate(id), "", 0));
    }
    private static String cookie(String name, String value, long seconds) {
        return ResponseCookie.from(name, value).secure(true).httpOnly(true).sameSite("Lax").path("/").maxAge(seconds).build().toString();
    }
    static String proof(HttpServletRequest request, String name) {
        if (request.getCookies() == null) return null;
        var values = Arrays.stream(request.getCookies()).filter(cookie -> name.equals(cookie.getName())).toList();
        if (values.size() != 1) return null;
        try { return OAuthProofs.requireOpaque(values.getFirst().getValue()); }
        catch (RuntimeException invalid) { return null; }
    }
    static void secure(HttpServletRequest request) {
        if (!request.isSecure()) throw new IllegalArgumentException("OAUTH_HTTPS_REQUIRED");
    }
    static void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) throw new IllegalArgumentException("OAUTH_QUERY_FORBIDDEN");
    }
}
