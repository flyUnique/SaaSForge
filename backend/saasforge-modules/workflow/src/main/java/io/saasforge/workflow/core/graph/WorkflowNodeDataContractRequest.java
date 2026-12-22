package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.util.Objects;
import java.util.Set;

public record WorkflowNodeDataContractRequest(
        Long appId,
        Long tenantId,
        String flowCode,
        int templateVersion,
        WorkflowNodeTemplate node,
        Set<String> outputPorts
) {

    public WorkflowNodeDataContractRequest(Long appId, Long tenantId, String flowCode, int templateVersion,
            WorkflowNodeTemplate node) {
        this(appId, tenantId, flowCode, templateVersion, node, Set.of());
    }

    public WorkflowNodeDataContractRequest {
        positive(appId, "appId");
        if (tenantId != null) {
            positive(tenantId, "tenantId");
        }
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        if (templateVersion < 1) {
            throw new IllegalArgumentException("templateVersion must be at least 1");
        }
        Objects.requireNonNull(node, "node must not be null");
        outputPorts = Set.copyOf(outputPorts);
    }

    private static void positive(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
