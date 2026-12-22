package io.saasforge.app.workflow.application;

import io.saasforge.security.PrincipalType;

import java.util.Objects;
import java.time.Instant;

public record ScheduleWorkflowGraphExecutionCommand(
        Long tenantId,
        Long sourceAppId,
        Long workflowInstanceId,
        String triggerReason,
        String triggerKey,
        PrincipalType requestedByType,
        Long requestedById,
        String executionReference,
        Instant nextRunAt
) {

    public ScheduleWorkflowGraphExecutionCommand(Long tenantId, Long sourceAppId, Long workflowInstanceId,
            String triggerReason, String triggerKey, PrincipalType requestedByType, Long requestedById) {
        this(tenantId, sourceAppId, workflowInstanceId, triggerReason, triggerKey, requestedByType, requestedById, null, null);
    }

    public ScheduleWorkflowGraphExecutionCommand(Long tenantId, Long sourceAppId, Long workflowInstanceId,
            String triggerReason, String triggerKey, PrincipalType requestedByType, Long requestedById,
            String executionReference) {
        this(tenantId, sourceAppId, workflowInstanceId, triggerReason, triggerKey, requestedByType, requestedById,
                executionReference, null);
    }

    public ScheduleWorkflowGraphExecutionCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        triggerReason = requireText(triggerReason, "triggerReason");
        triggerKey = requireText(triggerKey, "triggerKey");
        Objects.requireNonNull(requestedByType, "requestedByType must not be null");
        if (requestedById == null) {
            if (requestedByType != PrincipalType.SYSTEM) {
                throw new IllegalArgumentException("registered requester ID required");
            }
            executionReference = requireText(executionReference, "executionReference");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
