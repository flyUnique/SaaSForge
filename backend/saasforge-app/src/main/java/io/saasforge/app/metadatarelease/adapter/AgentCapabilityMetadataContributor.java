package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService.Definition;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService.Prepared;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService.Projection;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService.State;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas;
import io.saasforge.agent.application.mcp.AgentMcpToolSchemas;
import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentAuthorPresentation;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import java.util.Optional;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Full native capability publication with portable compensation edges and actual deployment admission. */
public final class AgentCapabilityMetadataContributor extends AbstractAgentGraphMetadataContributor<AgentCapabilityMetadataContributor.Recipe, State, Prepared, Projection> {
    record Recipe(AgentCapabilityPortableContent content, AgentCapabilityDeclaration deployment) { }
    private final AgentCapabilityInstallationService service;
    private final AgentCapabilityPortableArtifactExporter exporter;
    private final AgentCapabilityDeploymentPort deployment;
    private final AgentMcpConnectionRepository connections;

    public AgentCapabilityMetadataContributor(AgentCapabilityInstallationService service, AgentCapabilityPortableArtifactExporter exporter,
            AgentCapabilityDeploymentPort deployment, AgentMcpConnectionRepository connections, TenantBindingResolver tenants,
            Collection<EnvironmentBindingResolver> bindings, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        super(tenants, bindings, materials, json, clock);
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter);
        this.deployment = Objects.requireNonNull(deployment); this.connections = Objects.requireNonNull(connections);
    }
    protected RuntimeImpact installedImpact(Projection before, Recipe proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, true));
    }
    protected RuntimeImpact projectedImpact(Projection before, Projection proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, proposed.definition() != null));
    }

    @Override public String resourceType() { return "AGENT_CAPABILITY"; }
    @Override public int lockOrder() { return 101; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || access.securityContext().authMethod() != AuthenticationMethod.BEARER
                || !access.securityContext().hasPermission("agent:capability:manage")) throw invalid();
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef source) { return exporter.exportDependency(access, source); }

    @Override protected Bound<Recipe> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        var owner = resolveOwner(access, artifact, snapshots);
        var content = AgentCapabilityPortableContent.decode(artifact.payloadJson());
        if (!content.code().equals(artifact.ref().key().resourceCode()) || !content.dependencies().equals(artifact.dependencies()) || !artifact.attachments().isEmpty()) throw invalid();
        var slots = new LinkedHashMap<>(content.bindingSlots());
        var family = content.specification().executionTarget();
        if (family == AgentCapabilityExecutionTarget.LOCAL_TRUSTED) slots.put("agent.capability.executor", BindingValue.Kind.CODE_EXECUTOR);
        else if (family == AgentCapabilityExecutionTarget.MCP) slots.put("agent.capability.mcp.tool", BindingValue.Kind.MCP_TOOL);
        else throw new IllegalArgumentException("AGENT_CAPABILITY_DEPLOYMENT_PROJECTION_REQUIRED");
        requireBindings(access, owner, artifact, snapshots, slots);
        var permissionValues = ArtifactBindingKeys.values(artifact, snapshots, content.bindingSlots().keySet());
        if (family == AgentCapabilityExecutionTarget.LOCAL_TRUSTED) {
            var selected = ArtifactBindingKeys.values(artifact, snapshots, Set.of("agent.capability.executor")).get("agent.capability.executor");
            if (!(selected instanceof BindingValue.CodeReference reference) || !reference.code().equals(content.code())) throw invalid();
        }
        var declaration = content.deploymentDeclaration(permissionValues);
        if (family == AgentCapabilityExecutionTarget.MCP) {
            var selected = ArtifactBindingKeys.values(artifact, snapshots, Set.of("agent.capability.mcp.tool")).get("agent.capability.mcp.tool");
            if (!(selected instanceof BindingValue.McpMember member) || owner.tenantId() == null) throw invalid();
            var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
            var connection = connections.findById(scope, member.connectionId()).filter(row -> row.scope().equals(scope)).orElseThrow(this::invalid);
            var snapshot = connections.findLatestDiscovery(scope, connection.id()).filter(row -> row.scope().equals(scope)
                    && row.id().toString().equals(member.discoveryRevision())).orElseThrow(this::invalid);
            var tool = AgentMcpToolSchemas.tool(snapshot.toolsPayload(), member.memberCode());
            if (!tool.path("inputSchema").equals(declaration.specification().inputSchema())
                    || !AgentMcpToolSchemas.outputSchema(tool).equals(declaration.specification().outputSchema())) throw invalid();
            declaration = new AgentCapabilityDeclaration(declaration.code(), declaration.name(), declaration.kind(),
                    specification(declaration.specification(), AgentMcpCapabilitySchemas.input(connection, snapshot, tool, member.memberCode()), null));
        }
        service.inspect(access.securityContext(), owner, content.code());
        return new Bound<>(owner, new Recipe(content, declaration));
    }
    @Override protected String resourceDigest(ReleaseAccess access, InstallationMaterial material, Bound<Recipe> bound, boolean inspectResources) {
        var evidence = inspectResources ? service.inspectResources(access.securityContext(), bound.owner(), bound.definition().deployment(), access.requireExecutionFence())
                : service.lockResources(access.securityContext(), bound.owner(), bound.definition().deployment());
        return Objects.requireNonNull(evidence).revisionDigest();
    }
    @Override protected State inspect(ReleaseAccess access, Bound<Recipe> bound) { return service.inspect(access.securityContext(), bound.owner(), bound.definition().content().code()); }
    @Override protected State lock(ReleaseAccess access, Prepared prepared) { return service.lock(access.securityContext(), prepared); }
    @Override protected State lockMaterial(ReleaseAccess access, InstallationMaterial material) {
        var bound = bound(access, material); return service.lockHead(access.securityContext(), bound.owner(), bound.definition().content().code());
    }
    private Definition definition(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions) {
        var bound = bound(access, material); var recipe = bound.definition(); Long compensation = null;
        if (recipe.content().compensation() != null) {
            var selected = dependency(material, recipe.content().compensation(), versions);
            var source = service.export(access.securityContext(), selected.key().owner(), selected.key().resourceCode(), selected.versionId());
            AgentPortableReferences.capability(bound.owner(), selected.source(), source.version());
            if (!source.root().id().equals(selected.resourceId()) || !selected.revision().equals(new NativeMetadataRevision.StateDigest(
                    AgentCapabilityInstallationService.digest(source.version())))) throw invalid();
            compensation = source.version().id();
        }
        var declaration = recipe.deployment();
        return new Definition(declaration.code(), declaration.name(), declaration.kind(), specification(declaration.specification(), declaration.specification().inputSchema(), compensation));
    }
    @Override protected Publication<State> publishAgentMaterial(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions, Action action) {
        var bound = bound(access, material); var definition = definition(access, material, versions);
        var nativeReady = service.resume(access.securityContext(), bound.owner(), material.nativeReference(), definition,
                deployment.lock(access.securityContext(), bound.owner(), definition.declaration()));
        var result = service.publish(access.securityContext(), nativeReady, inspect(access, bound), action.pinned() ? AgentPublicationDisposition.PINNED : AgentPublicationDisposition.CURRENT);
        return new Publication<>(result.version().id(), result.after());
    }
    @Override protected Optional<Long> matchingVersion(ReleaseAccess access, InstallationMaterial material,
            Map<ArtifactRef, NativeVersion> versions, boolean currentOnly) {
        var bound = bound(access, material);
        return service.matchingActiveVersion(access.securityContext(), bound.owner(), definition(access, material, versions), currentOnly);
    }
    @Override protected State withdrawPinned(ReleaseAccess access, Prepared ready, Long installedId, State current) {
        return service.withdrawPinned(access.securityContext(), ready, installedId, current);
    }
    @Override protected Long selectedVersionId(State state) { return state.selected() == null ? null : state.selected().id(); }
    @Override protected void verifyWithdrawn(ReleaseAccess access, InstallationMaterial material, Long installedId) {
        var bound = bound(access, material);
        if (service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId).version().status() != AgentCapabilityVersionStatus.RETIRED) throw invalid();
    }
    @Override protected void requireWithdrawalState(ReleaseAccess access, InstallationMaterial material, String stateDigest) {
        var bound = bound(access, material);
        service.requireWithdrawalState(access.securityContext(), bound.owner(), bound.definition().content().code(), material.nativeReference(), stateDigest);
    }
    @Override protected void requirePublicationState(ReleaseAccess access, InstallationMaterial material, Long installedId, String stateDigest) {
        service.requirePublicationState(access.securityContext(), restorationPreparation(access, material, installedId), installedId, stateDigest);
    }
    @Override protected Projection projection(State state) {
        return new Projection(service.projection(state), state.root() == null || state.withdrawn() ? null : new AgentAuthorPresentation(state.root().name(), null));
    }
    @Override protected boolean absent(Projection value) { return value.definition() == null; }
    @Override protected Long parentId(State state) { return state.root() == null ? null : state.root().id(); }
    @Override protected String nativeDigest(State state) { return AgentCapabilityInstallationService.digest(state); }
    @Override protected String semanticDigest(Recipe recipe) { return AgentCapabilityInstallationService.digest(recipe); }
    @Override protected Prepared restorationPreparation(ReleaseAccess access, InstallationMaterial material, Long installedId) {
        var bound = bound(access, material);
        var installed = service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId);
        return service.resume(access.securityContext(), bound.owner(), material.nativeReference(), installed.definition(),
                deployment.lock(access.securityContext(), bound.owner(), installed.definition().declaration()));
    }
    @Override protected Projection beforeProjection(ReleaseAccess access, Prepared prepared, Long installedId) {
        return service.installationBeforeStateProjection(access.securityContext(), prepared, installedId);
    }
    @Override protected void validateRestoration(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired) {
        service.validateRestoration(access.securityContext(), prepared, installedId, current, desired.definition());
    }
    @Override protected void validateRestorationPlan(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired,
            Map<ArtifactRef, AppliedItem> packageItems) {
        service.validatePlannedRestoration(access.securityContext(), prepared, installedId, current, desired.definition(), plannedWithdrawals(access, packageItems));
    }
    @Override protected List<NativeDependency> restorationDependencies(ReleaseAccess access, Prepared prepared, Projection desired) {
        if (desired.definition() == null || desired.definition().specification().compensationCapabilityVersionId() == null) return List.of();
        return List.of(capabilityDependency(service.exportActiveDependency(access.securityContext(), prepared.owner(), desired.definition().specification().compensationCapabilityVersionId())));
    }
    @Override protected String restorationDigest(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired, boolean inspectResources) {
        AgentCapabilityDeploymentPort.Evidence evidence = null;
        if (desired.definition() != null) evidence = inspectResources ? service.inspectResources(access.securityContext(), prepared.owner(), desired.definition().declaration(), access.requireExecutionFence())
                : service.lockResources(access.securityContext(), prepared.owner(), desired.definition().declaration());
        var facts = new LinkedHashMap<String, Object>(); facts.put("installedId", installedId); facts.put("desired", desired); facts.put("deployment", evidence);
        return json.digestValue(facts);
    }
    @Override protected State restore(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired) {
        var evidence = desired.definition() == null ? null : deployment.lock(access.securityContext(), prepared.owner(), desired.definition().declaration());
        return service.restore(access.securityContext(), prepared, installedId, current,
                service.resumeRestoration(access.securityContext(), prepared, installedId, current, desired.definition(), evidence));
    }
    @Override protected Identity identity(ReleaseAccess access, InstallationMaterial material, Long installedId) {
        var bound = bound(access, material); var source = service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId);
        return new Identity(source.root().id(), source.version().id(), AgentCapabilityInstallationService.digest(source.version()), semanticDigest(bound.definition()));
    }
    @Override protected void verifyPublication(ReleaseAccess access, InstallationMaterial material, NativeVersion installed, Map<ArtifactRef, NativeVersion> versions) {
        var bound = bound(access, material); var expected = definition(access, material, versions);
        var source = service.export(access.securityContext(), bound.owner(), expected.code(), installed.versionId());
        // Author presentation belongs to the final parent head; every immutable version retains its full governance and exact references.
        if (source.version().status() != AgentCapabilityVersionStatus.ACTIVE || source.version().kind() != expected.kind()
                || !source.version().ref().capabilityCode().equals(expected.code()) || !source.definition().specification().equals(expected.specification())) throw invalid();
    }
    private static AgentCapabilitySpecification specification(AgentCapabilitySpecification s, tools.jackson.databind.JsonNode input, Long compensation) {
        return new AgentCapabilitySpecification(s.executionTarget(), input, s.outputSchema(), s.dataClassification(), s.requiredPermissions(), s.allowedPrincipalTypes(),
                s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(), s.retryPolicyPayload(), s.costModelPayload(),
                s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), compensation);
    }
}
