package io.saasforge.agent.application.runtime;


import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;

import java.util.Objects;

/** Resolves current restrictions; published releases never grant an exemption from a stricter policy. */
public final class EffectiveAgentPolicyResolver {
    private final AgentPolicyRepository policies;
    private final AgentProperties properties;

    public EffectiveAgentPolicyResolver(AgentPolicyRepository policies, AgentProperties properties) {
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public AgentPolicyContent resolve(AgentRuntimeScope scope, AgentRelease release, AgentCapabilityVersion capability) {
        if (!scope.sourceAppId().equals(release.scope().appId())
                || (release.scope().tenantId() != null && !scope.tenantId().equals(release.scope().tenantId()))) {
            throw new AgentRuntimePolicyException("AGENT_RELEASE_SCOPE_MISMATCH");
        }
        var hard = properties.platformHardPolicy();
        var content = release.content();
        AgentPolicyContent effective = tighten(new AgentPolicyContent(hard.executionEnabled(),
                hard.maxModelTurnsPerRun(), hard.maxToolCallsPerRun(), hard.maxWriteActionsPerRun(),
                hard.maxWallClockMillisPerRun(), hard.maxInputTokensPerRun(), hard.maxOutputTokensPerRun(),
                hard.maxOutputBytesPerRun(), hard.minimumRiskLevel(), hard.minimumApprovalMode()),
                new AgentPolicyContent(true, content.maxModelTurns(), content.maxToolCalls(), content.maxWriteActions(),
                        content.maxWallClockMillis(), content.maxInputTokens(), content.maxOutputTokens(),
                        content.maxOutputBytes(), content.minimumRiskLevel(), content.minimumApprovalMode()));
        MetadataOwner app = MetadataOwner.app(scope.sourceAppId());
        MetadataOwner tenant = MetadataOwner.tenant(scope.sourceAppId(), scope.tenantId());
        effective = apply(effective, app, AgentPolicyScope.APP, null);
        effective = apply(effective, tenant, AgentPolicyScope.TENANT, null);
        effective = apply(effective, app, AgentPolicyScope.AGENT_RELEASE, release.id());
        effective = apply(effective, tenant, AgentPolicyScope.AGENT_RELEASE, release.id());
        if (capability != null) {
            effective = apply(effective, app, AgentPolicyScope.CAPABILITY, capability.id());
            effective = apply(effective, tenant, AgentPolicyScope.CAPABILITY, capability.id());
            var risk = effective.minimumRiskLevel().tightestWith(capability.riskLevel());
            var approval = effective.minimumApprovalMode().tightestWith(capability.minimumApprovalMode());
            for (var binding : release.capabilityBindings()) {
                if (binding.capabilityVersionId().equals(capability.id()) && binding.capabilityRef().equals(capability.ref())) {
                    risk = risk.tightestWith(binding.riskLevel());
                    approval = approval.tightestWith(binding.minimumApprovalMode());
                }
            }
            effective = new AgentPolicyContent(effective.executionEnabled(), effective.maxModelTurns(),
                    effective.maxToolCalls(), effective.maxWriteActions(), effective.maxWallClockMillis(),
                    effective.maxInputTokens(), effective.maxOutputTokens(), effective.maxOutputBytes(), risk, approval);
        }
        return effective;
    }

    private AgentPolicyContent apply(AgentPolicyContent effective, MetadataOwner scope,
            AgentPolicyScope target, Long ref) {
        return policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), target, ref, AgentPolicyCodes.RUNTIME)
                .filter(policy -> policy.status() == AgentPolicyStatus.ACTIVE)
                .filter(policy -> policy.scope().appId().equals(scope.appId()))
                .filter(policy -> policy.scope().tenantId() == null || Objects.equals(policy.scope().tenantId(), scope.tenantId()))
                .map(AgentPolicy::content).map(policy -> tighten(effective, policy)).orElse(effective);
    }

    private static AgentPolicyContent tighten(AgentPolicyContent a, AgentPolicyContent b) {
        return new AgentPolicyContent(a.executionEnabled() && b.executionEnabled(),
                Math.min(a.maxModelTurns(), b.maxModelTurns()), Math.min(a.maxToolCalls(), b.maxToolCalls()),
                Math.min(a.maxWriteActions(), b.maxWriteActions()), Math.min(a.maxWallClockMillis(), b.maxWallClockMillis()),
                Math.min(a.maxInputTokens(), b.maxInputTokens()), Math.min(a.maxOutputTokens(), b.maxOutputTokens()),
                Math.min(a.maxOutputBytes(), b.maxOutputBytes()), a.minimumRiskLevel().tightestWith(b.minimumRiskLevel()),
                a.minimumApprovalMode().tightestWith(b.minimumApprovalMode()));
    }
}
