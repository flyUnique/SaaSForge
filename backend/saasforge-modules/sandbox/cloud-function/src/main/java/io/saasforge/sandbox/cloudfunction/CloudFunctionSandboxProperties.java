package io.saasforge.sandbox.cloudfunction;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.sandbox.cloud-function", ignoreUnknownFields = false)
public class CloudFunctionSandboxProperties {

    private boolean enabled;
    private Duration timeout = Duration.ofMinutes(5);
    private int maxInputBytes = 1024 * 1024;
    private int maxOutputBytes = 1024 * 1024;
    private Duration sessionIdleTimeout = Duration.ofMinutes(30);

    public String getProviderCode() { return CloudFunctionProviderBindingCodec.PROVIDER_CODE; }

    public String getProtocolVersion() { return CloudFunctionProviderBindingCodec.PROTOCOL_VERSION; }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    public int getMaxInputBytes() {
        return maxInputBytes;
    }

    public void setMaxInputBytes(int maxInputBytes) {
        this.maxInputBytes = maxInputBytes;
    }

    public int getMaxOutputBytes() {
        return maxOutputBytes;
    }

    public void setMaxOutputBytes(int maxOutputBytes) {
        this.maxOutputBytes = maxOutputBytes;
    }

    public Duration getSessionIdleTimeout() {
        return sessionIdleTimeout;
    }

    public void setSessionIdleTimeout(Duration sessionIdleTimeout) {
        this.sessionIdleTimeout = sessionIdleTimeout;
    }

    public void validate() {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (sessionIdleTimeout == null || sessionIdleTimeout.isZero() || sessionIdleTimeout.isNegative()) {
            throw new IllegalArgumentException("sessionIdleTimeout must be positive");
        }
        if (maxInputBytes < 1 || maxOutputBytes < 1) {
            throw new IllegalArgumentException("maxInputBytes and maxOutputBytes must be positive");
        }
    }

}
