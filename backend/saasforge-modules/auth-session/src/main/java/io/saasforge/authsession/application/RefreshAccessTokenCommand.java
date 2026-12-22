package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.function.Function;

public record RefreshAccessTokenCommand(
        String refreshToken,
        RefreshClientType clientType,
        String clientCode,
        Function<RefreshSessionPrincipal, SecurityContext> contextResolver
) {
    public RefreshAccessTokenCommand {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IllegalArgumentException("refreshToken must not be blank");
        }
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = RefreshSession.normalizeClientCode(clientCode);
        Objects.requireNonNull(contextResolver, "contextResolver must not be null");
    }
}
