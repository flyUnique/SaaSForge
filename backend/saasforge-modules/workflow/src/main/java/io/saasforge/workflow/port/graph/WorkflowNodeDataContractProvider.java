package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.graph.WorkflowNodeDataContract;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractRequest;

import java.util.Optional;

@FunctionalInterface
public interface WorkflowNodeDataContractProvider {

    Optional<WorkflowNodeDataContract> resolve(WorkflowNodeDataContractRequest request);
}
