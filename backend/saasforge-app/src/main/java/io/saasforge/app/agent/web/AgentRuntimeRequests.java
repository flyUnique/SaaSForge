package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;

public final class AgentRuntimeRequests {

    private AgentRuntimeRequests() {
    }

    public record CreateThread(
            String definitionId,
            String aliasCode,
            String idempotencyKey
    ) {
    }

    public record AppendRun(
            JsonNode content,
            String idempotencyKey
    ) {
    }

    public record CancelRun(String idempotencyKey) {
    }

    public record ReplayRun(String idempotencyKey, JsonNode content) {
    }
}
