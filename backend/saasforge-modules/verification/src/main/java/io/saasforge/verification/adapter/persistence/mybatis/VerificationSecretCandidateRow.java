package io.saasforge.verification.adapter.persistence.mybatis;

/** Persisted resource ownership for the platform credential-maintenance entry point. */
public record VerificationSecretCandidateRow(Long resourceId, Long tenantId, Long sourceAppId) {
    public VerificationSecretCandidateRow {
        if (resourceId == null || resourceId <= 0 || tenantId == null || tenantId <= 0
                || sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("credential candidate requires explicit resource, tenant and App IDs");
        }
    }
}
