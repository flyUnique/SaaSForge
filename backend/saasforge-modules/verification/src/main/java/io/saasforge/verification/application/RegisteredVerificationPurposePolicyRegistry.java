package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationPurpose;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class RegisteredVerificationPurposePolicyRegistry implements VerificationPurposePolicyRegistry {

    private final Map<Key, VerificationPurposePolicy> policies;

    public RegisteredVerificationPurposePolicyRegistry(Collection<? extends VerificationPurposePolicy> policies) {
        Objects.requireNonNull(policies, "policies must not be null");
        Map<Key, VerificationPurposePolicy> indexed = new LinkedHashMap<>();
        for (VerificationPurposePolicy policy : policies) {
            VerificationPurposePolicy requiredPolicy = Objects.requireNonNull(policy, "policy must not be null");
            Key key = new Key(
                    requiredPolicy.sourceAppId(),
                    Objects.requireNonNull(requiredPolicy.purpose(), "policy purpose must not be null")
            );
            if (indexed.putIfAbsent(key, requiredPolicy) != null) {
                throw new IllegalStateException("Duplicate verification purpose policy: " + key);
            }
        }
        this.policies = Map.copyOf(indexed);
    }

    @Override
    public VerificationPurposePolicy requirePolicy(Long sourceAppId, VerificationPurpose purpose) {
        Key key = new Key(
                Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                Objects.requireNonNull(purpose, "purpose must not be null")
        );
        VerificationPurposePolicy policy = policies.get(key);
        if (policy == null) {
            policy = policies.get(new Key(null, key.purpose()));
        }
        if (policy == null) {
            throw VerificationException.purposePolicyNotRegistered();
        }
        return policy;
    }

    private record Key(Long sourceAppId, VerificationPurpose purpose) {
    }
}
