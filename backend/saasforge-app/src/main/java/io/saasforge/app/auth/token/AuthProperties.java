package io.saasforge.app.auth.token;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.auth")
public class AuthProperties {

    private String tokenSecret = "saasforge-local-development-token-secret";
    private String otpLoginSecret;
    private Duration tokenTtl = Duration.ofHours(2);
    private Duration selectionTokenTtl = Duration.ofMinutes(5);

    public AuthProperties() {
    }

    public AuthProperties(String tokenSecret, Duration tokenTtl) {
        this(tokenSecret, tokenTtl, Duration.ofMinutes(5));
    }

    public AuthProperties(String tokenSecret, Duration tokenTtl, Duration selectionTokenTtl) {
        this.tokenSecret = tokenSecret;
        this.tokenTtl = tokenTtl;
        this.selectionTokenTtl = selectionTokenTtl;
    }

    public String tokenSecret() {
        if (tokenSecret == null || tokenSecret.isBlank()) {
            throw new IllegalArgumentException("tokenSecret must not be blank");
        }
        return tokenSecret;
    }

    public Duration tokenTtl() {
        if (tokenTtl == null || tokenTtl.isZero() || tokenTtl.isNegative()) {
            throw new IllegalArgumentException("tokenTtl must be positive");
        }
        return tokenTtl;
    }

    public Duration selectionTokenTtl() {
        if (selectionTokenTtl == null || selectionTokenTtl.isZero() || selectionTokenTtl.isNegative()) {
            throw new IllegalArgumentException("selectionTokenTtl must be positive");
        }
        return selectionTokenTtl;
    }

    public String otpLoginSecret() {
        if (otpLoginSecret == null || otpLoginSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("otpLoginSecret must be at least 32 bytes");
        }
        return otpLoginSecret;
    }

    public void setTokenSecret(String tokenSecret) {
        this.tokenSecret = tokenSecret;
    }

    public void setTokenTtl(Duration tokenTtl) {
        this.tokenTtl = tokenTtl;
    }

    public void setSelectionTokenTtl(Duration selectionTokenTtl) {
        this.selectionTokenTtl = selectionTokenTtl;
    }

    public void setOtpLoginSecret(String otpLoginSecret) {
        this.otpLoginSecret = otpLoginSecret;
    }
}
