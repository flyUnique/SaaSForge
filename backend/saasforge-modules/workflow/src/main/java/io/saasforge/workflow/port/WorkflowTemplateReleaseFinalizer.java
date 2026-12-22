package io.saasforge.workflow.port;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.template.WorkflowTemplateReleasePreparation;
import io.saasforge.metadata.MetadataScope;

public interface WorkflowTemplateReleaseFinalizer {
    WorkflowTemplate publish(SecurityContext context, WorkflowTemplateReleasePreparation prepared);

    WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope);

    static WorkflowTemplateReleaseFinalizer unavailable() {
        return new WorkflowTemplateReleaseFinalizer() {
            public WorkflowTemplate publish(SecurityContext context, WorkflowTemplateReleasePreparation prepared) { throw unavailableFailure(); }
            public WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope) { throw unavailableFailure(); }
        };
    }
    private static ApplicationException unavailableFailure() {
        return new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_RELEASE_UNAVAILABLE",
                "Workflow template release capability is unavailable");
    }
}
