package io.saasforge.authsession.port;

import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshToken;

import java.util.Objects;

public record RefreshTokenBundle(
        RefreshSession session,
        RefreshToken token
) {
    public RefreshTokenBundle {
        Objects.requireNonNull(session, "session must not be null");
        Objects.requireNonNull(token, "token must not be null");
    }
}
