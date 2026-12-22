package io.saasforge.audit.application;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record AuditLogQuery(
        SecurityContext context,
        String action,
        String resourceType,
        String resourceId,
        String traceId,
        Instant occurredFrom,
        Instant occurredTo,
        int pageNo,
        int pageSize
) {

    public AuditLogQuery {
        Objects.requireNonNull(context, "context must not be null");
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
        long offset = (long) (pageNo - 1) * pageSize;
        if (offset > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("offset must not exceed Integer.MAX_VALUE");
        }
    }

    public int offset() {
        return (int) ((long) (pageNo - 1) * pageSize);
    }
}
