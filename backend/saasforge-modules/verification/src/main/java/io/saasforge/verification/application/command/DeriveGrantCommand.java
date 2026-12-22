package io.saasforge.verification.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

public record DeriveGrantCommand(
        SecurityContext context,
        VerificationPurpose purpose
) {

    public DeriveGrantCommand {
        if (context == null || purpose == null) {
            throw new IllegalArgumentException("grant derivation requires context and explicit purpose");
        }
    }
}
