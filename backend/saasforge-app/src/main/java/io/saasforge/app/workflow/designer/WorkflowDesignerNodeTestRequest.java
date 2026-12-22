package io.saasforge.app.workflow.designer;

import io.saasforge.app.workflow.web.WorkflowTemplateDraftRequest;
import io.saasforge.common.json.JsonValues;

import java.util.Map;
import java.util.Set;

public record WorkflowDesignerNodeTestRequest(String flowCode, int version, WorkflowTemplateDraftRequest draft,
        String mode, String nodeKey, String edgeKey, Map<String, Object> sampleInput, String idempotencyKey) {
    public WorkflowDesignerNodeTestRequest {
        new WorkflowDesignerAnalysisRequest(flowCode, version, draft);
        if (!Set.of("ARGUMENTS", "MAPPING", "SAMPLE_OUTPUT", "TOOL", "CONDITION").contains(mode)) {
            throw new IllegalArgumentException("Unsupported workflow sample mode");
        }
        sampleInput = JsonValues.immutableJsonMap(sampleInput, "sampleInput");
    }

    WorkflowDesignerAnalysisRequest analysisRequest() { return new WorkflowDesignerAnalysisRequest(flowCode, version, draft); }
}
