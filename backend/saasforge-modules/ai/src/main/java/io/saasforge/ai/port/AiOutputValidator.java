package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;

public interface AiOutputValidator {

    void validate(JsonNode output, String outputJsonSchema);
}
