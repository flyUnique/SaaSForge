package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;

import java.util.List;
import java.util.Objects;

public record CreateWorkflowTemplateDraftCommand(
        SecurityContext context,
        MetadataScope scope,
        String flowCode,
        String flowName,
        WorkflowFlowMode flowMode,
        List<WorkflowNodeTemplate> nodes,
        WorkflowGraphDefinition graphDefinition
) {

    public CreateWorkflowTemplateDraftCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(flowMode, "flowMode must not be null");
        nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
        Objects.requireNonNull(graphDefinition, "graphDefinition must not be null");
    }

}
