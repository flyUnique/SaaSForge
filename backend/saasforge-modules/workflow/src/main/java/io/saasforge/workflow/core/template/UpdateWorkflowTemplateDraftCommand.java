package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;

import java.util.List;
import java.util.Objects;

public record UpdateWorkflowTemplateDraftCommand(
        SecurityContext context,
        MetadataScope scope,
        String flowCode,
        int version,
        String flowName,
        List<WorkflowNodeTemplate> nodes,
        WorkflowGraphDefinition graphDefinition,
        String expectedAuthoringDigest,
        String expectedRevisionDigest
) {

    public UpdateWorkflowTemplateDraftCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        if (expectedAuthoringDigest == null || expectedAuthoringDigest.isBlank()
                || expectedRevisionDigest == null || expectedRevisionDigest.isBlank()) {
            throw new IllegalArgumentException("expectedAuthoringDigest and expectedRevisionDigest are required");
        }
        nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
        Objects.requireNonNull(graphDefinition, "graphDefinition must not be null");
    }

}
