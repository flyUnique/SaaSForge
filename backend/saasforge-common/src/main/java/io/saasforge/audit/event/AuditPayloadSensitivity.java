package io.saasforge.audit.event;

public enum AuditPayloadSensitivity {
    PUBLIC,
    INTERNAL,
    SENSITIVE_MASKED,
    SECRET_REF
}
