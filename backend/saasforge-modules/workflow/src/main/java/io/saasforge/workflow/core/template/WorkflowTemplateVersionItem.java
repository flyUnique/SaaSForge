package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;

import java.time.Instant;

public record WorkflowTemplateVersionItem(
        MetadataScope scope,
        String flowCode,
        int version,
        WorkflowFlowMode flowMode,
        WorkflowTemplateStatus status,
        Instant publishedAt,
        Instant updatedAt
) {
}
