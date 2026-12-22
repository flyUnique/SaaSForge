package io.saasforge.verification.application;

import java.util.Optional;
import io.saasforge.security.SecurityContext;
import io.saasforge.verification.domain.VerificationPurpose;

import java.util.Objects;

public interface GrantAuthenticationService {

    boolean supports(String token);

    SecurityContext authenticate(String token);

    /** Resolves and authenticates from one current grant read, without a separate supports probe. */
    Optional<SecurityContext> tryAuthenticate(String token);

    static String purposeScope(VerificationPurpose purpose) {
        return "verification:purpose:" + Objects.requireNonNull(purpose, "purpose must not be null").value();
    }
}
