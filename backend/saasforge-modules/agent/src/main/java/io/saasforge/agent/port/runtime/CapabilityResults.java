package io.saasforge.agent.port.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;

import java.util.Objects;

public final class CapabilityResults {

    private CapabilityResults() {
    }

    public static CapabilityExecuted executed(
            Long toolCallId,
            JsonNode output,
            AgentUsageDelta usage
    ) {
        return executed(toolCallId, output, usage, false);
    }

    public static CapabilityExecuted executed(
            Long toolCallId,
            JsonNode output,
            AgentUsageDelta usage,
            boolean budgetOverrun
    ) {
        JsonNode requiredOutput = Objects.requireNonNull(output, "output must not be null");
        return new CapabilityExecuted(
                toolCallId,
                requiredOutput,
                AgentCanonicalJson.sha256Hex(requiredOutput),
                usage,
                budgetOverrun
        );
    }

    public static CapabilityRejected rejected(Long toolCallId, String policyCode) {
        return rejected(toolCallId, policyCode, policyCode);
    }

    public static CapabilityRejected rejected(Long toolCallId, String policyCode, String safeMessage) {
        return new CapabilityRejected(toolCallId, policyCode, safeMessage);
    }
}
