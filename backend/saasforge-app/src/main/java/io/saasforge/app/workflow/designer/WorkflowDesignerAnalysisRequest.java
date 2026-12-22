package io.saasforge.app.workflow.designer;

import io.saasforge.app.workflow.web.WorkflowTemplateDraftRequest;

import java.util.Objects;

public record WorkflowDesignerAnalysisRequest(String flowCode, int version, WorkflowTemplateDraftRequest draft) {
    public WorkflowDesignerAnalysisRequest {
        if (flowCode == null || flowCode.isBlank() || version < 1) {
            throw new IllegalArgumentException("Workflow template identity is required");
        }
        Objects.requireNonNull(draft, "draft must not be null");
    }
}
