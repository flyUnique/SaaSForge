package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplateStatus;

public record WorkflowTemplateCatalogQuery(
        MetadataScope scope,
        int pageNo,
        int pageSize,
        String keyword,
        WorkflowFlowMode flowMode,
        WorkflowTemplateStatus status
) {

    public WorkflowTemplateCatalogQuery {
        java.util.Objects.requireNonNull(scope, "scope must not be null");
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be positive");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }

    public int offset() {
        return Math.toIntExact((long) (pageNo - 1) * pageSize);
    }
}
