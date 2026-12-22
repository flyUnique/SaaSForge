package io.saasforge.agent.application.capability;

import io.saasforge.agent.core.capability.AgentCapabilityContentHasher;
import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Pure local declaration admission: no placeholder native IDs and no remote probes in finalization. */
public final class LocalCapabilityDeployment implements AgentCapabilityDeploymentPort {
    private final List<LocalTrustedCapabilityHandler> handlers;
    public LocalCapabilityDeployment(List<LocalTrustedCapabilityHandler> handlers) {
        this.handlers = List.copyOf(handlers);
        if (new HashSet<>(handlers).size() != handlers.size()) throw new IllegalArgumentException("Duplicate native local handler");
    }
    public AgentCapabilityExecutionTarget executionTarget() { return AgentCapabilityExecutionTarget.LOCAL_TRUSTED; }
    @Override
    public Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        fence.requireCurrent(false);
        return inspectLocal(owner, declaration);
    }
    private Evidence inspectLocal(NativeMetadataOwner owner, AgentCapabilityDeclaration declaration) {
        Objects.requireNonNull(owner); Objects.requireNonNull(declaration);
        if (declaration.specification().executionTarget() != executionTarget()) throw new IllegalArgumentException("Local capability declaration required");
        var matched = handlers.stream().filter(handler -> handler.supportsDefinition(declaration)).toList();
        if (matched.size() != 1) throw new IllegalStateException("AGENT_CAPABILITY_HANDLER_UNAVAILABLE");
        var revision = matched.getFirst().deploymentRevision(declaration);
        if (revision == null || !revision.matches("[0-9a-f]{64}")) throw new IllegalStateException("AGENT_CAPABILITY_HANDLER_REVISION_REQUIRED");
        var mapper = JsonContractSupport.strictMapper();
        var facts = mapper.valueToTree(new Facts(owner, declaration, revision));
        return new Evidence(Sha256Digests.bytes(JsonContractSupport.canonicalJson(facts).getBytes(StandardCharsets.UTF_8)));
    }
    @Override public Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration) { return inspectLocal(owner, declaration); }
    @Override
    public void verifyNativeVersion(AgentCapabilityVersion version) {
        if (version.executionTarget() != executionTarget() || !version.contentHash().equals(AgentCapabilityContentHasher.sha256Hex(AgentCapabilitySpecification.from(version))))
            throw new IllegalArgumentException("AGENT_CAPABILITY_NATIVE_HASH_INVALID");
    }
    @Override
    public AgentCapabilityVersion materialize(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            Long parentId, Long versionId, AgentCapabilityRef ref, Instant createdAt, Evidence evidence) {
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER || !owner.appId().equals(original.appId())
                || !ref.capabilityCode().equals(declaration.code()) || !Objects.requireNonNull(evidence).equals(lock(original, owner, declaration)))
            throw new IllegalStateException("AGENT_CAPABILITY_DEPLOYMENT_CHANGED");
        var spec = declaration.specification();
        return new AgentCapabilityVersion(versionId, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()), parentId, ref, declaration.kind(),
                executionTarget(), AgentCapabilityVersionStatus.STAGED, spec.inputSchema(), spec.outputSchema(), spec.dataClassification(), spec.requiredPermissions(),
                spec.allowedPrincipalTypes(), spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(), spec.minimumApprovalMode(), spec.idempotencyMode(),
                spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(), spec.maxInputBytes(), spec.maxOutputBytes(), spec.compensationCapabilityVersionId(),
                AgentCapabilityContentHasher.sha256Hex(spec), original.actor().actorId(), null, null, null, createdAt, createdAt, 0);
    }
    private record Facts(NativeMetadataOwner owner, AgentCapabilityDeclaration declaration, String handlerRevision) { }
}
