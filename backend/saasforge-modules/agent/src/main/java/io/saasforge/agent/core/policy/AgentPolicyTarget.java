package io.saasforge.agent.core.policy;

import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentPolicyTarget(AgentPolicyScope scope, Long scopeRefId) {

    public AgentPolicyTarget {
        Objects.requireNonNull(scope, "scope must not be null");
        if (scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT) {
            if (scopeRefId != null) {
                throw new IllegalArgumentException("scopeRefId must be null for " + scope + " policy target");
            }
        } else {
            scopeRefId = AgentContracts.requirePositiveId(scopeRefId, "scopeRefId");
        }
    }

    public static AgentPolicyTarget forApp() {
        return new AgentPolicyTarget(AgentPolicyScope.APP, null);
    }

    public static AgentPolicyTarget forTenant() {
        return new AgentPolicyTarget(AgentPolicyScope.TENANT, null);
    }

    public static AgentPolicyTarget forAgentRelease(Long releaseId) {
        return new AgentPolicyTarget(AgentPolicyScope.AGENT_RELEASE, releaseId);
    }

    public static AgentPolicyTarget forCapability(Long capabilityId) {
        return new AgentPolicyTarget(AgentPolicyScope.CAPABILITY, capabilityId);
    }
}
