package io.saasforge.app.workflow.web;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record WorkflowTemplateVersionResponse(
        @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope metadataScope,
        String flowCode,
        int version,
        WorkflowFlowMode flowMode,
        WorkflowTemplateStatus status,
        Instant publishedAt,
        Instant updatedAt
) {

    public static WorkflowTemplateVersionResponse from(WorkflowTemplateVersionItem item) {
        return new WorkflowTemplateVersionResponse(
                item.scope(), item.flowCode(), item.version(), item.flowMode(), item.status(),
                item.publishedAt(), item.updatedAt()
        );
    }
}
