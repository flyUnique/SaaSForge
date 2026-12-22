package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxContentDigests;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class SandboxFunctionRuntimeAccess {

    private final URI endpoint;
    private final List<SandboxFunctionRuntimeHeader> headers;
    private final String bindingDigest;

    private SandboxFunctionRuntimeAccess(URI endpoint, List<SandboxFunctionRuntimeHeader> headers, boolean loopbackHttp) {
        this.endpoint = validateEndpoint(endpoint, loopbackHttp);
        Objects.requireNonNull(headers, "headers must not be null");
        Set<String> names = new HashSet<>();
        for (SandboxFunctionRuntimeHeader header : headers) {
            SandboxFunctionRuntimeHeader value = Objects.requireNonNull(header, "headers must not contain null");
            if (!names.add(value.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("runtime headers contain a duplicate name: " + value.name());
            }
        }
        this.headers = List.copyOf(headers);
        this.bindingDigest = digest(this.endpoint, this.headers);
    }

    public static SandboxFunctionRuntimeAccess https(
            URI endpoint,
            List<SandboxFunctionRuntimeHeader> headers
    ) {
        return new SandboxFunctionRuntimeAccess(endpoint, headers, false);
    }

    public static SandboxFunctionRuntimeAccess loopbackHttp(
            URI endpoint,
            List<SandboxFunctionRuntimeHeader> headers
    ) {
        return new SandboxFunctionRuntimeAccess(endpoint, headers, true);
    }

    public String bindingDigest() {
        return bindingDigest;
    }

    URI endpoint() {
        return endpoint;
    }

    List<SandboxFunctionRuntimeHeader> headers() {
        return headers;
    }

    public void requireSameEndpoint(URI responseEndpoint) {
        if (!endpoint.equals(Objects.requireNonNull(responseEndpoint, "responseEndpoint must not be null"))) {
            throw new SandboxProtocolException("sandbox runtime response endpoint does not match the bound endpoint");
        }
    }

    @Override
    public String toString() {
        String safeEndpoint = endpoint.getScheme() + "://" + endpoint.getRawAuthority()
                + (endpoint.getRawPath() == null ? "" : endpoint.getRawPath())
                + (endpoint.getRawQuery() == null ? "" : "?[REDACTED]");
        return "SandboxFunctionRuntimeAccess[endpoint=" + safeEndpoint
                + ", headers=" + headers.stream().map(SandboxFunctionRuntimeHeader::name).toList()
                + ", bindingDigest=" + bindingDigest + "]";
    }

    private static URI validateEndpoint(URI endpoint, boolean loopbackHttp) {
        URI value = Objects.requireNonNull(endpoint, "endpoint must not be null");
        if (!value.isAbsolute() || value.getHost() == null || value.getUserInfo() != null || value.getFragment() != null) {
            throw new IllegalArgumentException("runtime endpoint must be an absolute URI without user info or fragment");
        }
        if (loopbackHttp) {
            if (!"http".equalsIgnoreCase(value.getScheme()) || !isLoopback(value.getHost())) {
                throw new IllegalArgumentException("loopback runtime endpoint must use HTTP on a loopback host");
            }
        } else if (!"https".equalsIgnoreCase(value.getScheme())) {
            throw new IllegalArgumentException("runtime endpoint must use HTTPS");
        }
        return value;
    }

    private static boolean isLoopback(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(value) || "127.0.0.1".equals(value) || "::1".equals(value);
    }

    private static String digest(URI endpoint, List<SandboxFunctionRuntimeHeader> headers) {
        StringBuilder canonical = new StringBuilder(endpoint.toASCIIString());
        headers.stream()
                .sorted(java.util.Comparator.comparing(header -> header.name().toLowerCase(Locale.ROOT)))
                .forEach(header -> canonical.append('\n')
                        .append(header.name().toLowerCase(Locale.ROOT))
                        .append(':').append(header.purpose())
                        .append(':').append(header.sensitiveValue()));
        return SandboxContentDigests.sha256(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }
}
