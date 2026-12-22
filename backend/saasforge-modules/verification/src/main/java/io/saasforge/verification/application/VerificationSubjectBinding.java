package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;

import java.util.Objects;

public record VerificationSubjectBinding(
        VerificationSubjectType subjectType,
        String subjectId,
        Long grantId,
        VerificationPurpose purpose,
        String createScope,
        String verifyScope,
        String consumeScope
) {

    public VerificationSubjectBinding {
        Objects.requireNonNull(subjectType, "subjectType must not be null");
        Objects.requireNonNull(subjectId, "subjectId must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        Objects.requireNonNull(createScope, "createScope must not be null");
        Objects.requireNonNull(verifyScope, "verifyScope must not be null");
        Objects.requireNonNull(consumeScope, "consumeScope must not be null");
    }
}
