package io.saasforge.managedfunction.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

@ConfigurationProperties(prefix = "saasforge.managed-function.writeback")
public class ManagedFunctionWritebackProperties {

    private String baseUrl;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public boolean isConfigured() {
        return hasText(getBaseUrl());
    }

    public URI requireBaseUri() {
        String configuredBaseUrl = requireText(getBaseUrl(), "managed function writeback baseUrl");
        URI uri = URI.create(configuredBaseUrl);
        validateBaseUri(uri);
        return uri;
    }

    private static void validateBaseUri(URI uri) {
        if (!uri.isAbsolute()
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "managed function writeback baseUrl must be an absolute http or https URI"
                            + " without user info, query or fragment"
            );
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            return;
        }
        if ("http".equalsIgnoreCase(uri.getScheme()) && isLoopbackHost(uri.getHost())) {
            return;
        }
        throw new IllegalArgumentException("managed function writeback baseUrl must use https outside loopback tests");
    }

    private static boolean isLoopbackHost(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String requireText(String value, String field) {
        if (!hasText(value)) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
