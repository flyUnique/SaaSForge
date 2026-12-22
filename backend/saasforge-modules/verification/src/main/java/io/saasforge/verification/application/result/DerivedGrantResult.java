package io.saasforge.verification.application.result;

import io.saasforge.verification.domain.VerificationPurpose;

import java.time.Instant;
import java.util.Set;

public record DerivedGrantResult(
        Long grantId,
        String grantCode,
        Instant expiresAt,
        VerificationPurpose purpose,
        Set<String> scopes
) {
    public DerivedGrantResult {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
