package io.saasforge.agent.application.capability;

import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentTarget;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Only explicitly registered native target families can admit deployment. */
public final class CompositeCapabilityDeployment implements AgentCapabilityDeploymentPort {
    private final Map<AgentCapabilityExecutionTarget, AgentCapabilityDeploymentPort> targets;
    public CompositeCapabilityDeployment(List<AgentCapabilityDeploymentTarget> targets) {
        var registered = new EnumMap<AgentCapabilityExecutionTarget, AgentCapabilityDeploymentPort>(AgentCapabilityExecutionTarget.class);
        for (var target : List.copyOf(targets)) {
            if (registered.putIfAbsent(target.executionTarget(), target.deployment()) != null)
                throw new IllegalArgumentException("Duplicate native capability target");
        }
        this.targets = Map.copyOf(registered);
    }
    private AgentCapabilityDeploymentPort target(AgentCapabilityExecutionTarget type) {
        var target = targets.get(Objects.requireNonNull(type));
        if (target == null) throw new IllegalStateException("AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
        return target;
    }
    @Override public Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        return target(declaration.specification().executionTarget()).inspect(original, owner, declaration, fence);
    }
    @Override public Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration) {
        return target(declaration.specification().executionTarget()).lock(original, owner, declaration);
    }
    @Override public void verifyNativeVersion(AgentCapabilityVersion version) { target(version.executionTarget()).verifyNativeVersion(version); }
    @Override public AgentCapabilityVersion materialize(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            Long parentId, Long versionId, AgentCapabilityRef ref, Instant createdAt, Evidence evidence) {
        return target(declaration.specification().executionTarget()).materialize(original, owner, declaration, parentId, versionId, ref, createdAt, evidence);
    }
}
