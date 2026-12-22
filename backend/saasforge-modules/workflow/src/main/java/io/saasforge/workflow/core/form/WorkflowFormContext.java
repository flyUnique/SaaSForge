package io.saasforge.workflow.core.form;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.runtime.GraphWorkflowFormView;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;

import java.util.Objects;

public record WorkflowFormContext(
        SecurityContext securityContext,
        WorkflowInstance instance,
        GraphWorkflowFormView node,
        WorkflowNodeRun nodeRun,
        WorkflowFormSchema schema
) {

    public WorkflowFormContext {
        Objects.requireNonNull(securityContext, "securityContext must not be null");
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(node, "node must not be null");
        Objects.requireNonNull(nodeRun, "nodeRun must not be null");
        if (!securityContext.appId().equals(instance.sourceAppId())
                || !securityContext.tenantId().equals(instance.tenantId())
                || !instance.instanceId().equals(nodeRun.workflowInstanceId())
                || !instance.tenantId().equals(nodeRun.tenantId())
                || !node.nodeRunId().equals(nodeRun.id())) {
            throw new IllegalArgumentException("Form node run must belong to the trusted workflow instance");
        }
        Objects.requireNonNull(schema, "schema must not be null");
    }
}
