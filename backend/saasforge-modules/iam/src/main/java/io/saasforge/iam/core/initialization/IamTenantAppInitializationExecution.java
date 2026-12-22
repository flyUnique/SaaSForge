package io.saasforge.iam.core.initialization;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record IamTenantAppInitializationExecution(
        Long executionId,
        Long tenantId,
        Long appId,
        Long templateId,
        Long templateVersionId,
        IamTenantAppInitializationExecutionStatus status,
        String triggerMode,
        Long asyncJobId,
        String idempotencyKey,
        Map<String, Object> summary,
        String errorSummary,
        PrincipalType triggeredByType,
        Long triggeredById,
        Instant startedAt,
        Instant finishedAt,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public IamTenantAppInitializationExecution {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        triggerMode = IamTenantAppInitializationRoleDefinition.requireText(triggerMode, "triggerMode must not be blank");
        idempotencyKey = IamTenantAppInitializationRoleDefinition.requireText(
                idempotencyKey,
                "idempotencyKey must not be blank"
        );
        summary = Map.copyOf(Objects.requireNonNull(summary, "summary must not be null"));
        Objects.requireNonNull(triggeredByType, "triggeredByType must not be null");
        IamTenantAppInitializationTemplate.requirePrincipalId(triggeredByType, triggeredById, "triggeredById");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public IamTenantAppInitializationExecution withAsyncJobId(Long nextAsyncJobId, Instant now) {
        return new IamTenantAppInitializationExecution(
                executionId,
                tenantId,
                appId,
                templateId,
                templateVersionId,
                status,
                triggerMode,
                nextAsyncJobId,
                idempotencyKey,
                summary,
                errorSummary,
                triggeredByType,
                triggeredById,
                startedAt,
                finishedAt,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public IamTenantAppInitializationExecution running(Instant now) {
        return withStatus(IamTenantAppInitializationExecutionStatus.RUNNING, Map.of(), null, now, null);
    }

    public IamTenantAppInitializationExecution succeeded(Map<String, Object> nextSummary, Instant now) {
        return withStatus(IamTenantAppInitializationExecutionStatus.SUCCEEDED, nextSummary, null, startedAt, now);
    }

    public IamTenantAppInitializationExecution failed(String error, Instant now) {
        return withStatus(IamTenantAppInitializationExecutionStatus.FAILED, summary, error, startedAt, now);
    }

    private IamTenantAppInitializationExecution withStatus(
            IamTenantAppInitializationExecutionStatus nextStatus,
            Map<String, Object> nextSummary,
            String nextError,
            Instant nextStartedAt,
            Instant nextFinishedAt
    ) {
        return new IamTenantAppInitializationExecution(
                executionId,
                tenantId,
                appId,
                templateId,
                templateVersionId,
                nextStatus,
                triggerMode,
                asyncJobId,
                idempotencyKey,
                nextSummary,
                nextError,
                triggeredByType,
                triggeredById,
                nextStartedAt,
                nextFinishedAt,
                createdAt,
                nextFinishedAt == null ? nextStartedAt : nextFinishedAt,
                versionNo + 1
        );
    }
}
