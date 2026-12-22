package io.saasforge.agent.port.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record CapabilityExecuted(
        Long toolCallId,
        JsonNode output,
        String outputDigest,
        AgentUsageDelta usage,
        boolean budgetOverrun
) implements CapabilityDispatchResult {
    public CapabilityExecuted {
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        output = Objects.requireNonNull(output, "output must not be null").deepCopy();
        outputDigest = AgentContracts.requireLowercaseHex64(outputDigest, "outputDigest");
        Objects.requireNonNull(usage, "usage must not be null");
    }

    @Override
    public JsonNode output() {
        return output.deepCopy();
    }

    @Override
    public String toString() {
        return "CapabilityExecuted[toolCallId=" + toolCallId
                + ",outputDigest=" + outputDigest
                + ",budgetOverrun=" + budgetOverrun + "]";
    }
}
