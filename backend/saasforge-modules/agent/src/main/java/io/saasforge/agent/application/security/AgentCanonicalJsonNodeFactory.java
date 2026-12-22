package io.saasforge.agent.application.security;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class AgentCanonicalJsonNodeFactory {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private AgentCanonicalJsonNodeFactory() {
    }

    static ObjectNode objectNode() {
        return OBJECT_MAPPER.createObjectNode();
    }

    static ArrayNode arrayNode() {
        return OBJECT_MAPPER.createArrayNode();
    }
}
