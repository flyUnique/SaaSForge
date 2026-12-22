package io.saasforge.notification.domain.http;

import java.time.Instant;

/** Immutable SYS_USER decision. Evidence is a bounded reference, never a secret or raw provider response. */
public record NotificationHttpReconciliation(Long id, Long sourceAppId, Long tenantId, Long bindingId, Long attemptId,
        String actionKey, Decision decision, String evidenceReference, Long actorId, Instant occurredAt,
        long expectedVersion, int oldGeneration, Long oldJobId, Instant oldDeadline,
        Integer newGeneration, Long newJobId, Instant newDeadline) {
    public enum Decision { CONFIRM_ACCEPTED, CONTINUE_UNKNOWN, ABANDON, RESUME_NOT_ACCEPTED }
    public NotificationHttpReconciliation {
        for (Long value : new Long[]{id,sourceAppId,tenantId,bindingId,actorId}) {
            if (value == null || value <= 0) throw new IllegalArgumentException("HTTP_RECONCILIATION_ACTOR_REQUIRED");
        }
        if (actionKey == null || !actionKey.matches("[A-Za-z0-9._:-]{8,128}") || decision == null || occurredAt == null
                || evidenceReference == null || evidenceReference.isBlank() || evidenceReference.length() > 1000
                || evidenceReference.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("HTTP_RECONCILIATION_INVALID");
        }
    }
}
