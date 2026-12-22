package io.saasforge.app.auth.token;

import java.time.Instant;

public record IssuedTenantSelectionToken(
        String tokenType,
        String selectionToken,
        Instant expiresAt
) {
}
