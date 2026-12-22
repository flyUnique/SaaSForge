package io.saasforge.workflow.port.graph;

import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;

import java.util.List;

/** Application-provided execution resource checks shared by GRAPH validation and publication. */
public interface WorkflowGraphCapabilityValidator {
    List<WorkflowTemplateValidationResult.Error> validate(SecurityContext context, WorkflowTemplate template);

    /** Blocks unsafe material in incomplete drafts without requiring an execution resource yet. */
    default List<WorkflowTemplateValidationResult.Error> validateDraftSafety(SecurityContext context, WorkflowNodeTemplate node) {
        return List.of();
    }

    /** Reauthorizes the original caller and validates capabilities for an explicit native installation owner. */
    List<WorkflowTemplateValidationResult.Error> validateInstallation(SecurityContext original, NativeMetadataOwner owner,
            WorkflowTemplate template);
}
