package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;

@FunctionalInterface
public interface WorkflowNodeExecutor {

    WorkflowNodeExecutionResult execute(WorkflowNodeExecutionContext context);
}
