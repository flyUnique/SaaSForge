package io.saasforge.authsession.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.auth-session")
public class AuthSessionProperties {

    private Duration adminWebIdleTtl = Duration.ofDays(7);
    private Duration miniappIdleTtl = Duration.ofDays(30);
    private Duration absoluteTtl = Duration.ofDays(90);
    private String refreshTokenPepper = "CHANGE_ME_REFRESH_TOKEN_PEPPER";

    public Duration getAdminWebIdleTtl() {
        return adminWebIdleTtl;
    }

    public void setAdminWebIdleTtl(Duration adminWebIdleTtl) {
        this.adminWebIdleTtl = adminWebIdleTtl;
    }

    public Duration getMiniappIdleTtl() {
        return miniappIdleTtl;
    }

    public void setMiniappIdleTtl(Duration miniappIdleTtl) {
        this.miniappIdleTtl = miniappIdleTtl;
    }

    public Duration getAbsoluteTtl() {
        return absoluteTtl;
    }

    public void setAbsoluteTtl(Duration absoluteTtl) {
        this.absoluteTtl = absoluteTtl;
    }

    public String getRefreshTokenPepper() {
        if (refreshTokenPepper == null || refreshTokenPepper.isBlank()) {
            throw new IllegalArgumentException("refreshTokenPepper must not be blank");
        }
        return refreshTokenPepper;
    }

    public void setRefreshTokenPepper(String refreshTokenPepper) {
        this.refreshTokenPepper = refreshTokenPepper;
    }
}
