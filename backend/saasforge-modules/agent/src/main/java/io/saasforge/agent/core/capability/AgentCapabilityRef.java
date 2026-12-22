package io.saasforge.agent.core.capability;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentCapabilityRef(String capabilityCode, int capabilityVersion) {

    public AgentCapabilityRef {
        capabilityCode = AgentContracts.requireNonBlank(capabilityCode, "capabilityCode");
        capabilityVersion = AgentContracts.requirePositive(capabilityVersion, "capabilityVersion");
    }

    public static AgentCapabilityRef of(String capabilityCode, int capabilityVersion) {
        return new AgentCapabilityRef(capabilityCode, capabilityVersion);
    }
}
