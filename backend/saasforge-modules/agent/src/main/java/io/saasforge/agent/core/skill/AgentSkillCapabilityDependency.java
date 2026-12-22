package io.saasforge.agent.core.skill;

import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentSkillCapabilityDependency(Long capabilityVersionId, AgentCapabilityRef capabilityRef) {

    public AgentSkillCapabilityDependency {
        capabilityVersionId = AgentContracts.requirePositiveId(capabilityVersionId, "capabilityVersionId");
        capabilityRef = Objects.requireNonNull(capabilityRef, "capabilityRef must not be null");
    }
}
