package io.saasforge.app.auth.token;

import java.time.Instant;

public record IssuedAuthToken(
        String tokenType,
        String accessToken,
        Instant expiresAt
) {
    public IssuedAuthToken {
        if (tokenType == null || tokenType.isBlank()) {
            throw new IllegalArgumentException("tokenType must not be blank");
        }
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("accessToken must not be blank");
        }
        if (expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null");
        }
    }
}
