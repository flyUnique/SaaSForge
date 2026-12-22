package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

import java.time.Duration;
import java.util.Set;

public record CreateGrantCommand(
        SecurityContext context,
        VerificationPurpose purpose,
        Set<String> scopes,
        Duration ttl
) {
    public CreateGrantCommand {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
