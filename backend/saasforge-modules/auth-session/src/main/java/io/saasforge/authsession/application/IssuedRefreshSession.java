package io.saasforge.authsession.application;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record IssuedRefreshSession(
        Long sessionId,
        String refreshToken,
        Instant refreshTokenExpiresAt,
        SecurityContext context
) {
    public IssuedRefreshSession {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IllegalArgumentException("refreshToken must not be blank");
        }
        Objects.requireNonNull(refreshTokenExpiresAt, "refreshTokenExpiresAt must not be null");
        Objects.requireNonNull(context, "context must not be null");
    }
}
