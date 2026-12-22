package io.saasforge.app.workflow.designer;

import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;

import java.util.List;
import java.util.Map;

/** A sample fact, never a WorkflowInstance or an approval decision. */
public record WorkflowDesignerNodeTestResponse(String mode, String status, Long templateId, String authoringDigest,
        String nodeKey, String edgeKey, Long jobId, Map<String, Object> output, List<String> selectedPorts,
        List<WorkflowTemplateValidationResult.Error> diagnostics, String unavailableReason) { }
