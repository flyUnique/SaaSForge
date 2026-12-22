package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowTemplate;
import java.nio.charset.StandardCharsets;

/** Exact snapshot identity; a candidate need not have a persisted ID. This is not authority. */
public record WorkflowDataContractOwner(Long appId, Long tenantId, String flowCode,
                                        int templateVersion, Long templateId) {
    public WorkflowDataContractOwner {
        if (appId == null || appId <= 0 || tenantId != null && tenantId <= 0
                || templateId != null && templateId <= 0 || templateVersion <= 0
                || flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("Invalid workflow data contract owner");
        }
        JsonValues.requireValidUtf16(flowCode, "Workflow flow code");
        if (flowCode.getBytes(StandardCharsets.UTF_8).length > 256) {
            throw new IllegalArgumentException("Invalid workflow data contract owner");
        }
    }

    public static WorkflowDataContractOwner from(WorkflowTemplate snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("Invalid workflow data contract owner");
        }
        return new WorkflowDataContractOwner(snapshot.appId(), snapshot.tenantId(), snapshot.flowCode(),
                snapshot.version(), snapshot.id());
    }
}
