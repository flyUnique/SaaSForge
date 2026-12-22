package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;

import java.time.Duration;
import java.util.Set;

public interface VerificationPurposePolicy {

    /**
     * Returns the source App this policy is bound to, or {@code null} when the
     * same business purpose policy applies to every trusted App context.
     */
    Long sourceAppId();

    VerificationPurpose purpose();

    VerificationGrantType initialGrantType();

    default Set<String> sessionGrantScopes() {
        return Set.of();
    }

    default Duration sessionGrantTtl() {
        return Duration.ZERO;
    }

    default Set<String> currentGrantUseScopes() {
        return Set.of();
    }
}
