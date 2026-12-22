package io.saasforge.app.workflow.web;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record WorkflowTemplateCatalogResponse(
        @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope metadataScope,
        String flowCode,
        String flowName,
        WorkflowFlowMode flowMode,
        int latestVersion,
        WorkflowTemplateStatus latestStatus,
        Integer publishedVersion,
        Instant publishedAt,
        Instant updatedAt
) {

    public static WorkflowTemplateCatalogResponse from(WorkflowTemplateCatalogItem item) {
        return new WorkflowTemplateCatalogResponse(
                item.scope(), item.flowCode(), item.flowName(), item.flowMode(), item.latestVersion(),
                item.latestStatus(), item.publishedVersion(), item.publishedAt(), item.updatedAt()
        );
    }
}
