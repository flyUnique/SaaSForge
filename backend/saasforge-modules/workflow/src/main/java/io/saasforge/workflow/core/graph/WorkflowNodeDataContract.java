package io.saasforge.workflow.core.graph;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record WorkflowNodeDataContract(
        WorkflowDataSchema inputSchema,
        Map<String, WorkflowDataSchema> outputSchemasByPort
) {

    public WorkflowNodeDataContract {
        Objects.requireNonNull(inputSchema, "inputSchema must not be null");
        Objects.requireNonNull(outputSchemasByPort, "outputSchemasByPort must not be null");
        TreeMap<String, WorkflowDataSchema> ordered = new TreeMap<>();
        outputSchemasByPort.forEach((name, schema) -> {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("output port must not be blank");
            }
            ordered.put(name, Objects.requireNonNull(schema, "output schema must not be null"));
        });
        outputSchemasByPort = Collections.unmodifiableMap(ordered);
    }
}
