package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;

public record AiExecutionResult(
        Long invocationId,
        Long asyncJobId,
        JsonNode output,
        boolean idempotent
) {
}
