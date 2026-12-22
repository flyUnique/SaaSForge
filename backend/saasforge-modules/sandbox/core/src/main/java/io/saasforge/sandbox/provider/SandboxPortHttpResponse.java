package io.saasforge.sandbox.provider;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Data only: callers must not render a sandbox response as same-origin active HTML. */
public record SandboxPortHttpResponse(int statusCode, Map<String, String> headers, byte[] body)
        implements SandboxProviderResultPayload {
    private static final Set<String> SAFE_HEADERS = Set.of("content-type", "content-language", "content-encoding");

    public SandboxPortHttpResponse {
        if (statusCode < 200 || statusCode > 599 || statusCode >= 300 && statusCode < 400) {
            throw new IllegalArgumentException("port HTTP redirects and invalid response statuses are forbidden");
        }
        Map<String, String> safe = new LinkedHashMap<>();
        Objects.requireNonNull(headers).forEach((key, value) -> {
            String name = Objects.requireNonNull(key).toLowerCase(Locale.ROOT);
            if (SAFE_HEADERS.contains(name) && value != null && value.length() <= 1024
                    && value.chars().noneMatch(character -> character < 32 || character > 126)) {
                safe.put(name, value);
            }
        });
        headers = Map.copyOf(safe);
        body = Objects.requireNonNull(body).clone();
        if (body.length > SandboxPortHttpRequest.MAX_RESPONSE_BYTES) {
            throw new IllegalArgumentException("port HTTP response exceeds the limit");
        }
    }

    public SandboxPortHttpResponse validateFor(SandboxPortHttpRequest request) {
        if (body.length > request.maxResponseBytes()) {
            throw new io.saasforge.sandbox.core.runtime.SandboxProtocolException("port HTTP response exceeds the requested limit");
        }
        return this;
    }

    @Override
    public byte[] body() { return body.clone(); }

    @Override
    public String toString() { return "SandboxPortHttpResponse[statusCode=" + statusCode + ", response=[REDACTED]]"; }
}
