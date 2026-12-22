package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;

import java.time.Duration;
import java.util.Objects;

public record RefreshSessionTtlPolicy(
        Duration adminWebIdleTtl,
        Duration miniappIdleTtl,
        Duration absoluteTtl
) {
    public RefreshSessionTtlPolicy {
        requirePositive(adminWebIdleTtl, "adminWebIdleTtl");
        requirePositive(miniappIdleTtl, "miniappIdleTtl");
        requirePositive(absoluteTtl, "absoluteTtl");
    }

    public Duration idleTtl(RefreshClientType clientType) {
        Objects.requireNonNull(clientType, "clientType must not be null");
        return switch (clientType) {
            case ADMIN_WEB, PORTAL_WEB, BUSINESS_WEB -> adminWebIdleTtl;
            case MINIAPP -> miniappIdleTtl;
        };
    }

    private static void requirePositive(Duration duration, String name) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
