package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.sandbox.e2b", ignoreUnknownFields = false)
public class E2bSandboxProperties {

    private boolean enabled;
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxMessageBytes = 64 * 1024 * 1024;
    private boolean allowInsecureHttpForTests;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProviderCode() {
        return "e2b";
    }

    public String getProtocolVersion() {
        return E2bProtocolManifest.current().protocolVersion();
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxMessageBytes() {
        return maxMessageBytes;
    }

    public void setMaxMessageBytes(int maxMessageBytes) {
        this.maxMessageBytes = maxMessageBytes;
    }

    public boolean isAllowInsecureHttpForTests() {
        return allowInsecureHttpForTests;
    }

    public void setAllowInsecureHttpForTests(boolean allowInsecureHttpForTests) {
        this.allowInsecureHttpForTests = allowInsecureHttpForTests;
    }

    public void validate() {
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        if (maxMessageBytes <= 0 || maxMessageBytes > 64 * 1024 * 1024) {
            throw new IllegalArgumentException("maxMessageBytes must be between 1 and 64 MiB");
        }
    }

    void validateControlUri(java.net.URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath() == null || uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw new IllegalArgumentException("controlBaseUri must be an absolute origin URI");
        }
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost());
        boolean official = "https".equalsIgnoreCase(uri.getScheme())
                && "api.e2b.app".equalsIgnoreCase(uri.getHost());
        if (!official
                && !(allowInsecureHttpForTests && loopback && "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("controlBaseUri must be the official E2B API origin");
        }
    }

}
