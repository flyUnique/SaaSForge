package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import java.util.Objects;

/** Lifecycle decision and the exact immutable request accepted for that scoped identity. */
public record AiInvocationRequestClaim(AiInvocationClaimResult result, JsonNode requestPayload) {
    public AiInvocationRequestClaim {
        Objects.requireNonNull(result, "result must not be null");
        requestPayload = Objects.requireNonNull(requestPayload, "requestPayload must not be null").deepCopy();
    }
    @Override public JsonNode requestPayload() { return requestPayload.deepCopy(); }
}
