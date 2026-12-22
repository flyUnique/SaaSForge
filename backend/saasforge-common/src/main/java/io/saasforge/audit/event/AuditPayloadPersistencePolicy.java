package io.saasforge.audit.event;

public enum AuditPayloadPersistencePolicy {
    NONE,
    SUMMARY_ONLY,
    MASKED,
    FULL_INTERNAL
}
