package io.saasforge.agent.application.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;

import java.util.Objects;

public record AgentFinalResponseValidation(
        JsonNode output,
        String outputDigest,
        long utf8Bytes,
        AgentDataClassification dataClassification
) {
    public AgentFinalResponseValidation {
        Objects.requireNonNull(output, "output must not be null");
        output = output.deepCopy();
        outputDigest = AgentContracts.requireLowercaseHex64(outputDigest, "outputDigest");
        utf8Bytes = AgentContracts.requireNonNegative(utf8Bytes, "utf8Bytes");
        Objects.requireNonNull(dataClassification, "dataClassification must not be null");
    }

    @Override
    public JsonNode output() {
        return output.deepCopy();
    }

    @Override
    public String toString() {
        return "AgentFinalResponseValidation[output=<redacted>, outputDigest=%s, utf8Bytes=%d, dataClassification=%s]"
                .formatted(outputDigest, utf8Bytes, dataClassification);
    }
}
