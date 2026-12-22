package io.saasforge.workflow.core.graph;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Validates caller values against a closed, attested START declaration without exposing input in errors. */
public final class WorkflowStartInputValidator {
    private final WorkflowTemplateContentHasher hasher;

    public WorkflowStartInputValidator(WorkflowTemplateContentHasher hasher) {
        this.hasher = Objects.requireNonNull(hasher);
    }

    public void validate(WorkflowStartInputContractAttestor.Attestation contract, Map<String, Object> input) {
        var limits = contract.limits();
        if (input == null || count(contract.shape(), input, limits, 0, "") > limits.maxEntries()
                || hasher.canonicalJsonBytes(input).length > limits.maxBytes()) {
            throw invalid("");
        }
    }

    private static int count(WorkflowValueShape shape, Object value, WorkflowDataLimits limits, int depth, String path) {
        if (value == null && shape.nullable()) {
            return 0;
        }
        if (shape instanceof WorkflowValueShape.ObjectShape object) {
            if (!(value instanceof Map<?, ?> values) || depth >= limits.maxDepth()
                    || !object.properties().keySet().containsAll(values.keySet())) {
                throw invalid(path);
            }
            int entries = values.size();
            for (var field : object.properties().entrySet()) {
                String name = field.getKey();
                String child = path.isEmpty() ? name : path + "." + name;
                if (values.containsKey(name)) {
                    entries += count(field.getValue().shape(), values.get(name), limits, depth + 1, child);
                } else if (field.getValue().required()) {
                    throw invalid(child);
                }
            }
            return entries;
        }
        if (shape instanceof WorkflowValueShape.ListShape list) {
            if (!(value instanceof List<?> items) || items.size() < list.minItems() || items.size() > list.maxItems()) {
                throw invalid(path);
            }
            for (var item : items) {
                count(list.items(), item, limits, depth + 1, path);
            }
            return items.size();
        }
        var scalar = (WorkflowValueShape.Scalar) shape;
        if (value instanceof String text && text.getBytes(StandardCharsets.UTF_8).length > limits.maxStringBytes()
                || value instanceof Number number && number.toString().length() > limits.maxNumberChars()) {
            throw invalid(path);
        }
        try {
            WorkflowDataValues.requireType(value, scalar.type(), null, scalar.nullable());
        } catch (IllegalArgumentException invalidType) {
            throw invalid(path);
        }
        return 0;
    }

    private static ApplicationException invalid(String path) {
        return new ApplicationException(ErrorType.BAD_REQUEST, "WORKFLOW_START_INPUT_INVALID",
                "Workflow start input does not match the published declaration", Map.of("field", path));
    }
}
