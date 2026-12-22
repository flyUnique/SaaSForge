package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;

import java.util.Objects;

public record AgentFinalResponsePolicy(
        String responseJsonSchema,
        long maxOutputBytes,
        AgentDataClassification responseDataClassification,
        AgentFinalResponseReferencePolicy referencePolicy,
        String policyDigest
) {
    public AgentFinalResponsePolicy {
        responseJsonSchema = AgentContracts.requireNonBlank(responseJsonSchema, "responseJsonSchema");
        maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        Objects.requireNonNull(responseDataClassification, "responseDataClassification must not be null");
        Objects.requireNonNull(referencePolicy, "referencePolicy must not be null");
        policyDigest = AgentContracts.requireLowercaseHex64(policyDigest, "policyDigest");
    }

    @Override
    public String toString() {
        return "AgentFinalResponsePolicy[maxOutputBytes=" + maxOutputBytes
                + ",responseDataClassification=" + responseDataClassification
                + ",referencePolicy=" + referencePolicy
                + ",policyDigest=" + policyDigest + "]";
    }
}
