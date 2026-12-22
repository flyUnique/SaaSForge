package io.saasforge.workflow.core.graph;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** One producer's output declarations, not request ownership or execution proof. */
public record WorkflowNodeOutputContract(WorkflowDataContractSources.ProducerBinding producerBinding,
        WorkflowDataContractSources.Catalog sources, WorkflowValueShape.ObjectShape executionOutputShape,
        Map<String, WorkflowValueShape.ObjectShape> outputShapesByPort, WorkflowDataLimits limits) {
    public WorkflowNodeOutputContract {
        WorkflowDataContractSources.require(producerBinding); WorkflowDataContractSources.require(sources);
        WorkflowDataContractSources.require(outputShapesByPort); WorkflowDataContractSources.require(limits);
        WorkflowValueShape.requireContractRoot(executionOutputShape);
        if (sources.producerBindings().size() != 1 || !sources.producerBindings().containsValue(producerBinding)
                || !sources.reducerBindings().isEmpty()) throw WorkflowDataContractSources.invalid();
        String bindingId = sources.producerBindings().keySet().iterator().next();
        String producerNode = null;
        for (WorkflowDataContractSources.Fact fact : sources.sourceFacts().values()) {
            if (fact instanceof WorkflowDataContractSources.RegisteredProducer producer) {
                if (producerNode != null || !bindingId.equals(producer.producerBindingId()) || producer.reducerBindingId() != null) {
                    throw WorkflowDataContractSources.invalid();
                }
                producerNode = producer.nodeKey();
            } else if (!(fact instanceof WorkflowDataContractSources.Envelope)) throw WorkflowDataContractSources.invalid();
        }
        if (producerNode == null) throw WorkflowDataContractSources.invalid();
        for (WorkflowDataContractSources.Fact fact : sources.sourceFacts().values()) {
            if (!producerNode.equals(fact.nodeKey())) throw WorkflowDataContractSources.invalid();
        }
        WorkflowDataContractSources.Budget budget = new WorkflowDataContractSources.Budget();
        budget.value(Map.of("producerBinding", producerBinding, "sources", sources, "executionOutputShape", executionOutputShape,
                "outputShapesByPort", outputShapesByPort, "limits", limits));
        Set<String> used = new TreeSet<>(WorkflowDataContractSources.validateOrigins(executionOutputShape, sources, true));
        for (Map.Entry<String, WorkflowValueShape.ObjectShape> entry : outputShapesByPort.entrySet()) {
            WorkflowDataContractSources.requireKey(entry.getKey()); WorkflowValueShape.requireContractRoot(entry.getValue());
            used.addAll(WorkflowDataContractSources.validateOrigins(entry.getValue(), sources, true));
        }
        if (!used.equals(sources.sourceFacts().keySet())) throw WorkflowDataContractSources.invalid();
        outputShapesByPort = WorkflowDataContractSources.sorted(outputShapesByPort);
    }
}
