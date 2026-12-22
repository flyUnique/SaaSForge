package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.graph.WorkflowNodeDataContractRequest;
import io.saasforge.workflow.core.graph.WorkflowNodeOutputContract;

import java.util.Optional;

/** Output metadata only; resolving a declaration must not execute its producer. */
public interface WorkflowNodeOutputContractProvider {
    Optional<WorkflowNodeOutputContract> resolve(WorkflowNodeDataContractRequest request);
}
