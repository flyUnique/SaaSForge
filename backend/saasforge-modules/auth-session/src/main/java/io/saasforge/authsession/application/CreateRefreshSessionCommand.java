package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateRefreshSessionCommand(
        SecurityContext context,
        RefreshClientType clientType,
        String clientCode,
        io.saasforge.authsession.domain.SessionAuthenticationOrigin origin
) {
    public CreateRefreshSessionCommand {
        Objects.requireNonNull(origin, "origin must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(clientType, "clientType must not be null");
        clientCode = RefreshSession.normalizeClientCode(clientCode);
    }
}
