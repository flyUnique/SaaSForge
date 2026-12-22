package io.saasforge.agent.core.skill;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.support.AgentContracts;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record AgentSkillContent(
        String body,
        JsonNode resourceRefs,
        JsonNode applicability
) {
    private static final int MAX_BODY_BYTES = 65_536;
    private static final int MAX_PAYLOAD_BYTES = 65_536;

    public AgentSkillContent {
        body = AgentContracts.requireNonBlank(body, "body");
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("body is too long");
        }
        resourceRefs = requireArrayPayload(resourceRefs, "resourceRefs");
        applicability = requireObjectPayload(applicability, "applicability");
    }

    @Override
    public JsonNode resourceRefs() {
        return resourceRefs.deepCopy();
    }

    @Override
    public JsonNode applicability() {
        return applicability.deepCopy();
    }

    static JsonNode requireArrayPayload(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isArray()) {
            throw new IllegalArgumentException(field + " must be a JSON array");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return value.deepCopy();
    }

    static JsonNode requireObjectPayload(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isObject()) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return value.deepCopy();
    }
}
