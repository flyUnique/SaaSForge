package io.saasforge.workflow.core.runtime;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowValueShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** Source-free extension metadata, not an execution proof or runtime value guard. */
public record WorkflowLoopReducerContract(
        String reducerKey,
        String declarationVersion,
        String contentHash,
        ObjectShape outputShape,
        ObjectShape acceptedIterationShape,
        WorkflowDataLimits limits
) {
    private static final Pattern SHA_256 = Pattern.compile("sha256:[0-9a-f]{64}");

    public WorkflowLoopReducerContract {
        requireText(reducerKey);
        requireText(declarationVersion);
        if (contentHash == null || !SHA_256.matcher(contentHash).matches() || limits == null) {
            throw invalid();
        }
        requireRoot(outputShape);
        requireRoot(acceptedIterationShape);
        requireSourceFree(outputShape);
        requireSourceFree(acceptedIterationShape);
        requireIteration(acceptedIterationShape);
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank()) {
            throw invalid();
        }
        try {
            JsonValues.requireValidUtf16(value, "Workflow reducer declaration text");
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > 256) {
            throw invalid();
        }
    }

    private static void requireRoot(ObjectShape shape) {
        try {
            WorkflowValueShape.requireContractRoot(shape);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static void requireSourceFree(WorkflowValueShape shape) {
        if (!shape.sourceFactIds().isEmpty()) {
            throw invalid();
        }
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> object.properties().values().forEach(property -> requireSourceFree(property.shape()));
            case WorkflowValueShape.ListShape list -> requireSourceFree(list.items());
        }
    }

    private static void requireIteration(ObjectShape shape) {
        if (!shape.properties().keySet().equals(Set.of("iterationNo", "nodeOutputs"))) {
            throw invalid();
        }
        Property iterationNo = shape.properties().get("iterationNo");
        if (!iterationNo.required() || !(iterationNo.shape() instanceof Scalar scalar)
                || scalar.type() != WorkflowDataType.NUMBER || scalar.nullable()) {
            throw invalid();
        }
        Property nodeOutputs = shape.properties().get("nodeOutputs");
        if (!nodeOutputs.required() || !(nodeOutputs.shape() instanceof ObjectShape outputs) || outputs.nullable()) {
            throw invalid();
        }
        for (Property nodeOutput : outputs.properties().values()) {
            if (nodeOutput.required() || !(nodeOutput.shape() instanceof ObjectShape output) || output.nullable()) {
                throw invalid();
            }
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid workflow loop reducer contract");
    }
}
