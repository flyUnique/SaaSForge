package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowLoopReduceContext(
        Long tenantId,
        Long workflowInstanceId,
        String loopNodeKey,
        String reducerKey,
        Map<String, Object> reducerConfig,
        List<WorkflowLoopIterationOutput> iterations,
        Instant reducedAt
) {

    public WorkflowLoopReduceContext {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(workflowInstanceId, "workflowInstanceId must not be null");
        loopNodeKey = WorkflowRuntimeContracts.requireText(loopNodeKey, "loopNodeKey");
        reducerKey = WorkflowRuntimeContracts.requireText(reducerKey, "reducerKey");
        reducerConfig = WorkflowRuntimeContracts.copyMap(reducerConfig, "reducerConfig");
        iterations = WorkflowRuntimeContracts.copyList(iterations, "iterations");
        Objects.requireNonNull(reducedAt, "reducedAt must not be null");
    }
}
