package io.saasforge.workflow.core;

import io.saasforge.common.json.JsonValues;

import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.template.WorkflowTemplateAudit;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowTemplate(
        Long id,
        Long appId,
        Long tenantId,
        String flowCode,
        String flowName,
        WorkflowFlowMode flowMode,
        int version,
        WorkflowTemplateStatus status,
        String serviceScope,
        List<WorkflowNodeTemplate> nodes,
        Map<String, Object> templateConfig,
        WorkflowGraphDefinition graphDefinition,
        Map<String, Object> compiledPayload,
        String contentHash,
        String description,
        Instant publishedAt,
        WorkflowTemplateAudit audit
) {

    public WorkflowTemplate {
        Objects.requireNonNull(appId, "appId must not be null");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        if (tenantId != null && tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive when present");
        }
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        if (flowName == null || flowName.isBlank()) {
            throw new IllegalArgumentException("flowName must not be blank");
        }
        Objects.requireNonNull(flowMode, "flowMode must not be null");
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1");
        }
        Objects.requireNonNull(status, "status must not be null");
        nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
        templateConfig = JsonValues.immutableMap(templateConfig, "templateConfig");
        graphDefinition = Objects.requireNonNull(graphDefinition, "graphDefinition must not be null");
        compiledPayload = JsonValues.immutableMap(compiledPayload, "compiledPayload");
        Objects.requireNonNull(audit, "audit must not be null");
    }

    public boolean appShared() {
        return tenantId == null;
    }

    public boolean tenantOverride() {
        return tenantId != null;
    }

}
