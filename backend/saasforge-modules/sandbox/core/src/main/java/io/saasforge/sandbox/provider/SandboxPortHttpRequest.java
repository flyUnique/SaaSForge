package io.saasforge.sandbox.provider;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A bounded request to an existing scoped lease; never a caller-selected endpoint or credential. */
public record SandboxPortHttpRequest(SandboxProviderRequests.SandboxPortLeaseReference lease, String method,
        String pathWithQuery, Map<String, String> headers, byte[] body, int maxResponseBytes)
        implements SandboxProviderRequests.SandboxProviderRequest {
    public static final int MAX_BODY_BYTES = 65536;
    public static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private static final Set<String> HEADERS = Set.of("accept", "content-type", "accept-language");

    public SandboxPortHttpRequest {
        Objects.requireNonNull(lease, "lease must not be null");
        if (!METHODS.contains(method)) {
            throw new IllegalArgumentException("unsupported port HTTP method");
        }
        validatePath(pathWithQuery);
        Objects.requireNonNull(headers, "headers must not be null");
        Map<String, String> normalized = new LinkedHashMap<>();
        headers.forEach((key, value) -> {
            String name = Objects.requireNonNull(key).toLowerCase(Locale.ROOT);
            if (!HEADERS.contains(name) || value == null || value.length() > 1024
                    || value.chars().anyMatch(character -> character < 32 || character > 126)
                    || normalized.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("unsupported or invalid port HTTP header");
            }
        });
        headers = Map.copyOf(normalized);
        body = Objects.requireNonNull(body, "body must not be null").clone();
        if (body.length > MAX_BODY_BYTES || maxResponseBytes < 1 || maxResponseBytes > MAX_RESPONSE_BYTES) {
            throw new IllegalArgumentException("port HTTP body limit exceeded");
        }
        if ((method.equals("GET") || method.equals("HEAD")) && body.length != 0) {
            throw new IllegalArgumentException("GET and HEAD port requests cannot contain a body");
        }
    }

    public static void validatePath(String value) {
        if (value == null || value.length() > 4096 || !value.startsWith("/") || value.startsWith("//")
                || value.indexOf('\\') >= 0 || value.chars().anyMatch(character -> character < 32 || character > 126)) {
            throw new IllegalArgumentException("port HTTP path must be a bounded relative path");
        }
        URI uri = URI.create(value);
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("port HTTP endpoint overrides are forbidden");
        }
        String path = uri.getRawPath();
        for (int pass = 0; pass < 5; pass++) {
            if (path.indexOf('\\') >= 0 || path.startsWith("//")
                    || path.chars().anyMatch(character -> character < 32)
                    || java.util.Arrays.stream(path.split("/", -1)).anyMatch(part -> part.equals("..") || part.equals("."))) {
                throw new IllegalArgumentException("port HTTP path traversal is forbidden");
            }
            if (path.indexOf('%') < 0) {
                return;
            }
            path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        }
        throw new IllegalArgumentException("port HTTP path is excessively encoded");
    }

    @Override
    public byte[] body() { return body.clone(); }

    @Override
    public String toString() {
        return "SandboxPortHttpRequest[lease=[REDACTED], method=" + method + ", request=[REDACTED]]";
    }
}
