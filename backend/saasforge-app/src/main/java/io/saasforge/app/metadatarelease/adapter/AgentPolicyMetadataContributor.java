package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService.Definition;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService.Prepared;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService.Projection;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService.State;
import io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Policy publication and relaxation remain governed by the fresh native policy service. */
public final class AgentPolicyMetadataContributor extends AbstractOwnedMetadataContributor<Definition, State, Prepared, Projection> {
    private final AgentPolicyInstallationService service;
    private final AgentPolicyPortableArtifactExporter exporter;
    private final Map<BindingValue.Kind, AgentNativeVersionBindingResolver> versions;
    private final TenantBindingResolver tenants;
    public AgentPolicyMetadataContributor(AgentPolicyInstallationService service, AgentPolicyPortableArtifactExporter exporter,
            AgentNativeVersionBindingResolver releases, AgentNativeVersionBindingResolver capabilities, TenantBindingResolver tenants,
            InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        super(materials, json, clock); this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter); this.tenants = Objects.requireNonNull(tenants);
        if (releases.kind() != BindingValue.Kind.AGENT_RELEASE || capabilities.kind() != BindingValue.Kind.AGENT_CAPABILITY) throw invalid();
        this.versions = Map.of(releases.kind(), releases, capabilities.kind(), capabilities);
    }
    protected RuntimeImpact installedImpact(Projection before, Definition proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, true));
    }
    protected RuntimeImpact projectedImpact(Projection before, Projection proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, proposed.definition() != null));
    }

    public String resourceType() { return "AGENT_POLICY"; }
    public int lockOrder() { return 104; }
    public MetadataTypeDescriptor descriptor() { return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
            MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED); }
    public void authorize(ReleaseAccess access) { if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("agent:policy:manage")) throw invalid(); }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef source) { return exporter.exportDependency(access, source); }
    protected Bound<Definition> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        var key = artifact.ref().key(); var source = artifact.ref();
        if (!key.resourceType().equals(resourceType()) || !Set.of("APP", "TENANT").contains(key.metadataScope()) || !key.appCode().equals(access.appCode())
                || artifact.schemaVersion() != 1 || !artifact.dependencies().isEmpty() || !artifact.attachments().isEmpty() || !artifact.capabilities().isEmpty()
                || !json.artifactDigest(key, source.originDomain(), source.version(), 1, artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(source.portableDigest())) throw invalid();
        var content = AgentPolicyPortableContent.decode(artifact.payloadJson());
        var slots = new LinkedHashMap<String, BindingValue.Kind>();
        content.bindingSlots().forEach((slot, kind) -> slots.put(ArtifactBindingKeys.logicalKey(source, slot), kind));
        if (key.metadataScope().equals("TENANT")) slots.put(InstallationOwnerResolver.tenantRequirement(key).logicalKey(), BindingValue.Kind.TENANT);
        if (!slots.keySet().equals(snapshots.keySet()) || artifact.environmentRequirements().size() != slots.size()
                || !slots.keySet().equals(artifact.environmentRequirements().stream().map(value -> value.logicalKey()).collect(Collectors.toSet()))) throw invalid();
        NativeMetadataOwner owner;
        if (key.metadataScope().equals("APP")) owner = new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
        else {
            var requirement = InstallationOwnerResolver.tenantRequirement(key); var snapshot = snapshots.get(requirement.logicalKey());
            if (!(snapshot.value() instanceof BindingValue.Tenant selected) || !artifact.environmentRequirements().contains(requirement)
                    || !tenants.resolve(new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), "metadata-release:binding:read"), requirement, snapshot.value()).equals(snapshot.target())) throw invalid();
            owner = new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), selected.tenantId());
        }
        Long targetId = null;
        if (content.targetLogicalKey() == null) { if (!key.resourceCode().equals(content.code())) throw invalid(); }
        else {
            String targetKey = ArtifactBindingKeys.logicalKey(source, content.targetLogicalKey());
            var requirement = artifact.environmentRequirements().stream().filter(value -> value.logicalKey().equals(targetKey)).findFirst().orElseThrow(this::invalid);
            var snapshot = snapshots.get(requirement.logicalKey()); var expected = content.bindingSlots().get(content.targetLogicalKey());
            if (!requirement.kind().equals(expected.name()) || snapshot.value().kind() != expected) throw invalid();
            var resolver = versions.get(expected); var scope = new BindingScope(access, owner, "metadata-release:binding:read");
            if (!resolver.resolve(scope, requirement, snapshot.value()).equals(snapshot.target())) throw invalid();
            try {
                var contract = io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(requirement.contractJson());
                var fields = key.resourceCode().split(":", -1);
                if (fields.length != 5 || !fields[0].equals(content.code()) || !fields[1].equals(content.scope().name())
                        || !Set.of("APP", "TENANT").contains(fields[2]) || !fields[3].equals(contract.path("logicalCode").asText())
                        || !fields[4].equals(contract.path("sourceVersion").asText())) throw invalid();
            } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
            targetId = resolver.resolveVersionId(scope, requirement, snapshot.value());
        }
        var values = ArtifactBindingKeys.values(artifact, snapshots, content.bindingSlots().keySet());
        var definition = content.toDefinition(values, targetId); service.validate(access.securityContext(), owner, definition); return new Bound<>(owner, definition);
    }
    protected Prepared nativePreparation(ReleaseAccess access, InstallationMaterial material, Bound<Definition> bound) { return service.prepare(access.securityContext(), bound.owner(), material.nativeReference(), bound.definition()); }
    protected State inspect(ReleaseAccess access, Bound<Definition> bound) { return service.inspect(access.securityContext(), bound.owner(), bound.definition()); }
    protected State lock(ReleaseAccess access, Prepared prepared) { return service.lock(access.securityContext(), prepared); }
    protected Publication<State> publish(ReleaseAccess access, Prepared prepared, State expected) {
        var result = service.publish(access.securityContext(), prepared, expected); return new Publication<>(result.policy().id(), result.after());
    }
    protected Projection projection(State state) { return new Projection(service.projection(state)); }
    protected boolean absent(Projection projection) { return projection.definition() == null; }
    protected boolean usesNamespaceHead() { return true; }
    protected Long parentId(State state) { return state.history().stream().max(Comparator.comparingInt(io.saasforge.agent.core.policy.AgentPolicy::policyVersion)).map(io.saasforge.agent.core.policy.AgentPolicy::id).orElse(null); }
    protected String nativeDigest(State state) { return AgentPolicyInstallationService.digest(state); }
    protected String semanticDigest(Definition definition) { return AgentPolicyInstallationService.digest(definition); }
    protected Projection beforeProjection(ReleaseAccess access, Prepared prepared, Long id) { return new Projection(service.installationBeforeProjection(access.securityContext(), prepared, id)); }
    protected void validateRestoration(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { service.validateRestoration(access.securityContext(), prepared, id, current, desired.definition()); }
    protected State restore(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { return service.restore(access.securityContext(), prepared, id, current, desired.definition()); }
    protected Identity identity(ReleaseAccess access, InstallationMaterial material, Long id) {
        var bound = bound(access, material); var source = service.export(access.securityContext(), bound.owner(), bound.definition(), id);
        return new Identity(source.policy().id(), source.policy().id(), AgentPolicyInstallationService.digest(source), semanticDigest(source.definition()));
    }
}
