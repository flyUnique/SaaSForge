package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationPurpose;

public interface VerificationPurposePolicyRegistry {

    VerificationPurposePolicy requirePolicy(Long sourceAppId, VerificationPurpose purpose);
}
