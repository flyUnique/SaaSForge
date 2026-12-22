package io.saasforge.app.workflow.web;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record WorkflowTemplateResponse(
        @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
        String flowCode,
        String flowName,
        WorkflowFlowMode flowMode,
        int version,
        WorkflowTemplateStatus status,
        List<WorkflowTemplateNodeResponse> nodes,
        WorkflowGraphDefinition graphDefinition,
        Instant publishedAt,
        String authoringDigest,
        String revisionDigest
) {

    public static WorkflowTemplateResponse from(WorkflowTemplate template) {
        WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
        return new WorkflowTemplateResponse(
                template.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT,
                template.flowCode(),
                template.flowName(),
                template.flowMode(),
                template.version(),
                template.status(),
                template.nodes().stream().map(WorkflowTemplateNodeResponse::from).toList(),
                template.graphDefinition(),
                template.publishedAt(),
                hasher.authoringDigest(template),
                hasher.revisionDigest(template)
        );
    }

    public record WorkflowTemplateNodeResponse(
            String nodeKey,
            String nodeName,
            WorkflowOwnerType ownerType,
            String viewCode,
            int sortNo,
            boolean required,
            Map<String, Object> nextRules,
            Map<String, Object> actionSchema,
            Map<String, Object> config,
            Map<String, Object> extension,
            WorkflowNodeType nodeType
    ) {

        private static WorkflowTemplateNodeResponse from(WorkflowNodeTemplate node) {
            return new WorkflowTemplateNodeResponse(
                    node.nodeKey(),
                    node.nodeName(),
                    node.ownerType(),
                    node.viewCode(),
                    node.sortNo(),
                    node.required(),
                    node.nextRules(),
                    node.actionSchema(),
                    node.config(),
                    node.extension(),
                    node.nodeType()
            );
        }
    }
}
