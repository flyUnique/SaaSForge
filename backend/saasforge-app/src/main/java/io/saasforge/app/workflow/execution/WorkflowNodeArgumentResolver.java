package io.saasforge.app.workflow.execution;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class WorkflowNodeArgumentResolver {

    private WorkflowNodeArgumentResolver() {
    }

    public static JsonNode resolve(
            Map<String, Object> nodeConfig,
            Map<String, Object> inputRefs,
            ObjectMapper objectMapper
    ) {
        Map<String, Object> requiredConfig = Objects.requireNonNull(nodeConfig, "nodeConfig must not be null");
        Map<String, Object> requiredInputRefs = Objects.requireNonNull(inputRefs, "inputRefs must not be null");
        ObjectMapper requiredMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Object argumentRefsValue = requiredConfig.get("argumentRefs");
        if (!requiredConfig.containsKey("arguments") && argumentRefsValue == null) {
            return requiredMapper.valueToTree(requiredInputRefs);
        }

        ObjectNode arguments = argumentsNode(requiredConfig.get("arguments"), requiredMapper);
        if (argumentRefsValue != null) {
            resolveArgumentRefs(argumentRefsValue, requiredInputRefs, requiredMapper)
                    .forEach((argumentName, inputValue) -> arguments.set(
                            argumentName,
                            requiredMapper.valueToTree(inputValue)
                    ));
        }
        return arguments;
    }

    private static ObjectNode argumentsNode(Object value, ObjectMapper objectMapper) {
        if (value == null) {
            return objectMapper.createObjectNode();
        }
        JsonNode node = objectMapper.valueToTree(value);
        if (!node.isObject()) {
            throw new IllegalArgumentException("arguments must be an object");
        }
        return ((ObjectNode) node).deepCopy();
    }

    private static Map<String, Object> resolveArgumentRefs(
            Object value,
            Map<String, Object> inputRefs,
            ObjectMapper objectMapper
    ) {
        JsonNode refs = objectMapper.valueToTree(value);
        if (!refs.isObject()) {
            throw new IllegalArgumentException("argumentRefs must be an object");
        }
        Map<String, Object> resolved = new LinkedHashMap<>();
        refs.properties().iterator().forEachRemaining(entry -> {
            String argumentName = requireText(entry.getKey(), "argumentRefs key");
            JsonNode refValue = entry.getValue();
            if (!refValue.isTextual() || refValue.textValue().isBlank()) {
                throw new IllegalArgumentException("argumentRefs value must be text");
            }
            String inputRefKey = refValue.textValue().strip();
            if (!inputRefs.containsKey(inputRefKey)) {
                throw new IllegalArgumentException("argumentRefs input value is missing");
            }
            resolved.put(argumentName, inputRefs.get(inputRefKey));
        });
        return java.util.Collections.unmodifiableMap(resolved);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must be text");
        }
        return value.strip();
    }
}
