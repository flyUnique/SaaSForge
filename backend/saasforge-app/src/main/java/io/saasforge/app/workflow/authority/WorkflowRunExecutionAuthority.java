package io.saasforge.app.workflow.authority;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;

import java.time.Instant;
import java.util.Objects;

public record WorkflowRunExecutionAuthority(
        Long tenantId,
        Long sourceAppId,
        Long workflowInstanceId,
        AgentRunIdentitySnapshot identitySnapshot,
        Instant createdAt,
        ManualStart manualStart
) {

    public WorkflowRunExecutionAuthority(Long tenantId, Long sourceAppId, Long workflowInstanceId,
            AgentRunIdentitySnapshot identitySnapshot, Instant createdAt) {
        this(tenantId, sourceAppId, workflowInstanceId, identitySnapshot, createdAt, null);
    }

    public record ManualStart(String requestId, String digest) {
        public ManualStart {
            requireRequestId(requestId);
            if (digest == null || !digest.matches("sha256:[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Invalid manual workflow request binding");
            }
        }

        public static void requireRequestId(String id) {
            if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
                throw new IllegalArgumentException("Invalid workflow start request ID");
            }
        }
    }

    public WorkflowRunExecutionAuthority {
        tenantId = requirePositive(tenantId, "tenantId");
        sourceAppId = requirePositive(sourceAppId, "sourceAppId");
        workflowInstanceId = requirePositive(workflowInstanceId, "workflowInstanceId");
        identitySnapshot = Objects.requireNonNull(identitySnapshot, "identitySnapshot must not be null");
        if (!tenantId.equals(identitySnapshot.tenantId())
                || !sourceAppId.equals(identitySnapshot.sourceAppId())) {
            throw new IllegalArgumentException("workflow authority scope must match identity snapshot scope");
        }
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
