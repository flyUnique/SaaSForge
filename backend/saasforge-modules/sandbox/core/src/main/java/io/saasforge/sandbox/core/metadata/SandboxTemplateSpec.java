package io.saasforge.sandbox.core.metadata;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;

@JsonPropertyOrder({"runtimeContract", "runtimeFamily"})
public record SandboxTemplateSpec(String runtimeContract, RuntimeFamily runtimeFamily) {

    private static final ObjectMapper OBJECT_MAPPER = tools.jackson.databind.json.JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public SandboxTemplateSpec {
        runtimeContract = requireIdentifier(runtimeContract, "runtimeContract");
        Objects.requireNonNull(runtimeFamily, "runtimeFamily must not be null");
    }

    public static SandboxTemplateSpec fromJson(String snapshot) {
        if (snapshot == null || snapshot.isBlank()) {
            throw new IllegalArgumentException("template snapshot must not be blank");
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(snapshot);
            if (!node.isObject()) {
                throw new IllegalArgumentException("template snapshot must be a JSON object");
            }
            return OBJECT_MAPPER.treeToValue(node, SandboxTemplateSpec.class);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("template snapshot is invalid", exception);
        }
    }

    public String canonicalJson() {
        try {
            return OBJECT_MAPPER.writeValueAsString(this);
        } catch (Exception exception) {
            throw new IllegalStateException("template snapshot cannot be encoded", exception);
        }
    }

    private static String requireIdentifier(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (!value.equals(value.trim()) || !value.matches("^[a-zA-Z][a-zA-Z0-9._-]*$")) {
            throw new IllegalArgumentException(field + " must be an identifier");
        }
        return value;
    }

    public enum RuntimeFamily {
        GENERIC,
        PYTHON,
        NODE,
        BROWSER
    }
}
