package io.saasforge.notification.adapter.persistence.mybatis;

/** Persisted resource ownership for the platform credential-maintenance entry point. */
public record NotificationSecretCandidateRow(Long resourceId, Long tenantId, Long sourceAppId) {
    public NotificationSecretCandidateRow {
        if (resourceId == null || resourceId <= 0 || tenantId == null || tenantId <= 0
                || sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("credential candidate requires explicit resource, tenant and App IDs");
        }
    }
}
