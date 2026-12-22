package io.saasforge.workflow.port.approval;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowApprovalCandidateQuery(
        Long sourceAppId,
        Long tenantId,
        Long workflowInstanceId,
        Long nodeRunId,
        Long approvalTaskId,
        Map<String, Object> assigneePolicy,
        List<String> snapshotCandidateKeys,
        Map<String, Object> inputRefs
) {

    public WorkflowApprovalCandidateQuery {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        Objects.requireNonNull(approvalTaskId, "approvalTaskId must not be null");
        assigneePolicy = Map.copyOf(Objects.requireNonNull(assigneePolicy, "assigneePolicy must not be null"));
        snapshotCandidateKeys = List.copyOf(Objects.requireNonNull(
                snapshotCandidateKeys,
                "snapshotCandidateKeys must not be null"
        ));
        inputRefs = Map.copyOf(Objects.requireNonNull(inputRefs, "inputRefs must not be null"));
    }
}
