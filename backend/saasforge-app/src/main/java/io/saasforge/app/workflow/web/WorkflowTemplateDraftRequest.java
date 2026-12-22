package io.saasforge.app.workflow.web;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowTemplateDraftRequest(
        @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
        String flowName,
        WorkflowFlowMode flowMode,
        List<WorkflowTemplateNodeRequest> nodes,
        WorkflowGraphDefinition graphDefinition,
        String expectedAuthoringDigest,
        String expectedRevisionDigest
) implements io.saasforge.app.web.support.MetadataScopeBodyContract {

    public WorkflowTemplateDraftRequest {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(flowMode, "flowMode must not be null");
        Objects.requireNonNull(graphDefinition, "graphDefinition must not be null");
        nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
    }

    public List<WorkflowNodeTemplate> toNodeTemplates() {
        return nodes.stream().map(WorkflowTemplateNodeRequest::toDomain).toList();
    }



    public record WorkflowTemplateNodeRequest(
            String nodeKey,
            String nodeName,
            WorkflowNodeType nodeType,
            WorkflowOwnerType ownerType,
            String viewCode,
            int sortNo,
            boolean required,
            Map<String, Object> nextRules,
            Map<String, Object> actionSchema,
            Map<String, Object> config,
            Map<String, Object> extension
    ) {

        public WorkflowTemplateNodeRequest {
            Objects.requireNonNull(nodeType, "nodeType must not be null");
            nextRules = Map.copyOf(Objects.requireNonNull(nextRules, "nextRules must not be null"));
            actionSchema = Map.copyOf(Objects.requireNonNull(actionSchema, "actionSchema must not be null"));
            config = Map.copyOf(Objects.requireNonNull(config, "config must not be null"));
            extension = Map.copyOf(Objects.requireNonNull(extension, "extension must not be null"));
        }

        private WorkflowNodeTemplate toDomain() {
            return new WorkflowNodeTemplate(
                    nodeKey,
                    nodeName,
                    nodeType,
                    ownerType,
                    viewCode,
                    sortNo,
                    required,
                    nextRules,
                    actionSchema,
                    config,
                    extension
            );
        }
    }
}
