package io.saasforge.workflow.core.graph;

import java.util.List;
import java.util.TreeSet;

/** Finite stable references, never recursively embedded predecessor versions. */
public record WorkflowDataContractDerivation(Kind kind, List<String> inputContractIds,
                                             List<String> sourceFactIds, String mappingEdgeKey) {
    public enum Kind { START, PRODUCER, PASSTHROUGH, MAPPING, JOIN_SUMMARY, HTTP_RESULT, LOOP_CARRY,
        LOOP_LAST, LOOP_COLLECT, LOOP_REDUCE, NO_OUTPUT }

    public WorkflowDataContractDerivation {
        WorkflowDataContractSources.require(kind);
        inputContractIds = references(inputContractIds, false);
        sourceFactIds = references(sourceFactIds, true);
        if (kind == Kind.MAPPING) WorkflowDataContractSources.requireKey(mappingEdgeKey);
        else if (mappingEdgeKey != null) throw WorkflowDataContractSources.invalid();
    }

    private static List<String> references(List<String> values, boolean facts) {
        WorkflowDataContractSources.require(values);
        new WorkflowDataContractSources.Budget().value(values);
        TreeSet<String> sorted = new TreeSet<>();
        for (String value : values) {
            if (facts) WorkflowDataContractSources.requireDigest(value);
            else WorkflowDataContractSlots.requireId(value);
            if (!sorted.add(value)) throw WorkflowDataContractSources.invalid();
        }
        if (facts && sorted.size() > 1024) throw WorkflowDataContractSources.limit();
        return List.copyOf(sorted);
    }
}
