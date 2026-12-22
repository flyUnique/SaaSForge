package io.saasforge.audit.adapter.retention;

import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.adapter.persistence.mybatis.AuditRetentionCandidateRow;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.ExecutionScope;

import java.util.List;
import java.util.Objects;

final class AuditRetentionSupport {

    private AuditRetentionSupport() {
    }

    static String targetCode(String base, ExecutionScope scope) {
        return base + (scope == ExecutionScope.PLATFORM ? "-platform" : "");
    }

    static String classTarget(AuditRetentionClass retentionClass, ExecutionScope scope) {
        return targetCode(switch (retentionClass) {
            case OPERATIONAL -> "audit-log-operational";
            case SECURITY -> "audit-log-security";
            case REGULATED -> "audit-log-regulated";
        }, scope);
    }

    static AuditRetentionClass targetClass(String target, ExecutionScope scope) {
        for (var retentionClass : AuditRetentionClass.values()) {
            if (classTarget(retentionClass, scope).equals(target)) return retentionClass;
        }
        throw new IllegalArgumentException("unknown audit class hold target");
    }

    static RetentionResourceScope resourceScope(ExecutionScope scope) {
        return scope == ExecutionScope.APP ? RetentionResourceScope.APP : RetentionResourceScope.TENANT;
    }

    static void requireScope(RetentionCleanupContext context, ExecutionScope scope) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.resourceScope() != resourceScope(scope)) {
            throw new IllegalArgumentException("audit retention resource scope does not match target");
        }
        scope.validate(context.tenantId(), context.sourceAppId());
    }

    static RetentionCandidateBatch batch(
            List<AuditRetentionCandidateRow> rows,
            RetentionAction action,
            int limit
    ) {
        List<AuditRetentionCandidateRow> requiredRows = Objects.requireNonNull(rows, "rows must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (requiredRows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = requiredRows.stream()
                .map(row -> new RetentionCandidate(row.resourceId(), action, row.eligibleAt()))
                .toList();
        AuditRetentionCandidateRow last = requiredRows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                requiredRows.size() == limit
        );
    }

    static void requireAction(
            RetentionAction actual,
            RetentionAction expected,
            List<Long> resourceIds
    ) {
        if (actual != expected) {
            throw new IllegalArgumentException("retention action must be " + expected);
        }
        if (resourceIds == null || resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
    }
}
