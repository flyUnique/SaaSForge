package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;

import java.time.Instant;

public record WorkflowTemplateCatalogItem(
        MetadataScope scope,
        String flowCode,
        String flowName,
        WorkflowFlowMode flowMode,
        int latestVersion,
        WorkflowTemplateStatus latestStatus,
        Integer publishedVersion,
        Instant publishedAt,
        Instant updatedAt
) {
}
