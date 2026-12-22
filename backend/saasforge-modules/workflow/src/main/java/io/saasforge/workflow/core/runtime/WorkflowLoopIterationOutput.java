package io.saasforge.workflow.core.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record WorkflowLoopIterationOutput(
        int iterationNo,
        Map<String, Map<String, Object>> nodeOutputs
) {

    public WorkflowLoopIterationOutput {
        iterationNo = WorkflowRuntimeContracts.requirePositive(iterationNo, "iterationNo");
        Objects.requireNonNull(nodeOutputs, "nodeOutputs must not be null");
        Map<String, Map<String, Object>> copiedOutputs = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> entry : nodeOutputs.entrySet()) {
            copiedOutputs.put(
                    WorkflowRuntimeContracts.requireText(entry.getKey(), "nodeKey"),
                    WorkflowRuntimeContracts.copyMap(entry.getValue(), "nodeOutputRefs")
            );
        }
        nodeOutputs = Collections.unmodifiableMap(copiedOutputs);
    }
}
