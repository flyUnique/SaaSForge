package io.saasforge.app.metadatarelease.adapter.binding;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

final class BindingContracts {
    private static final ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private BindingContracts() { }

    static JsonNode read(EnvironmentRequirement requirement, Set<String> fields) {
        try {
            JsonNode value = JSON.readTree(requirement.contractJson());
            if (value == null || !value.isObject() || value.size() != fields.size()) throw invalid();
            value.propertyNames().iterator().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
            if (!value.path("schemaVersion").isIntegralNumber() || !value.path("schemaVersion").canConvertToInt() || value.path("schemaVersion").intValue() != 1) throw invalid();
            return value;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_CONTRACT_INVALID", exception);
        }
    }

    static String text(JsonNode value, String field) {
        JsonNode node = value.get(field);
        if (node == null || !node.isTextual() || node.textValue().isBlank()
                || !node.textValue().equals(node.textValue().trim()) || node.textValue().length() > 2048) throw invalid();
        return node.textValue();
    }

    static String digest(JsonNode value, String field) {
        String result = text(value, field);
        if (!result.matches("[0-9a-f]{64}")) throw invalid();
        return result;
    }

    static <E extends Enum<E>> Set<E> enums(JsonNode value, String field, Class<E> type) {
        JsonNode nodes = value.get(field);
        if (nodes == null || !nodes.isArray() || nodes.size() > 128) throw invalid();
        Set<E> results = new HashSet<>();
        for (JsonNode node : nodes) {
            if (!node.isTextual() || !results.add(Enum.valueOf(type, node.textValue()))) throw invalid();
        }
        return Set.copyOf(results);
    }

    static IllegalArgumentException invalid() { return new IllegalArgumentException("ENVIRONMENT_BINDING_CONTRACT_INVALID"); }
}
