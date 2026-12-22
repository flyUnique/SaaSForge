package io.saasforge.audit.domain;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Objects;

public record AuditLogSearchCriteria(
        ExecutionScope executionScope,
        Long sourceAppId,
        Long tenantId,
        String action,
        String resourceType,
        String resourceId,
        String traceId,
        Instant occurredFrom,
        Instant occurredTo
) {

    public AuditLogSearchCriteria {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
    }
}
