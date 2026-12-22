package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService.Definition;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService.Prepared;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService.Projection;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService.State;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.definition.AgentAuthorPresentation;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import java.util.Optional;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Complete native release governance and pinned capability/skill graph, applied by the owning release service. */
public final class AgentReleaseMetadataContributor extends AbstractAgentGraphMetadataContributor<AgentReleaseMetadataContributor.Recipe, State, Prepared, Projection> {
    record Recipe(AgentReleasePortableContent content, AgentReleaseContent nativeContent, Map<String, BindingValue> values, Map<String, io.saasforge.metadatarelease.core.model.TargetFileReference> files) { }
    private final AgentReleaseInstallationService service;
    private final AgentReleasePortableArtifactExporter exporter;
    private final AgentCapabilityInstallationService capabilities;
    private final AgentSkillInstallationService skills;
    public AgentReleaseMetadataContributor(AgentReleaseInstallationService service, AgentReleasePortableArtifactExporter exporter,
            AgentCapabilityInstallationService capabilities, AgentSkillInstallationService skills, TenantBindingResolver tenants,
            Collection<EnvironmentBindingResolver> bindings, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        super(tenants, bindings, materials, json, clock);
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter);
        this.capabilities = Objects.requireNonNull(capabilities); this.skills = Objects.requireNonNull(skills);
    }
    protected RuntimeImpact installedImpact(Projection before, Recipe proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, true), aliases());
    }
    protected RuntimeImpact projectedImpact(Projection before, Projection proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.definition() != null, proposed.definition() != null), aliases());
    }
    private static RuntimeImpact.Effect aliases() {
        return new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES, new RuntimeImpact.UnavailableValue(), new RuntimeImpact.UnchangedValue());
    }

    @Override public String resourceType() { return "AGENT_RELEASE"; }
    @Override public int lockOrder() { return 103; }
    @Override public MetadataTypeDescriptor descriptor() { return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
            MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED); }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || access.securityContext().authMethod() != AuthenticationMethod.BEARER
                || !access.securityContext().hasPermission("agent:definition:manage")) throw invalid();
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef source) { return exporter.exportDependency(access, source); }
    @Override protected Bound<Recipe> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        return bind(access, artifact, snapshots, null);
    }
    @Override protected Bound<Recipe> bindMaterial(ReleaseAccess access, InstallationMaterial material) {
        return bind(access, material.artifact(), material.bindings(), material.files());
    }
    private Bound<Recipe> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots,
            Map<String, io.saasforge.metadatarelease.core.model.TargetFileReference> files) {
        var owner = resolveOwner(access, artifact, snapshots); var content = AgentReleasePortableContent.decode(artifact.payloadJson());
        if (!content.code().equals(artifact.ref().key().resourceCode()) || !content.dependencies().equals(artifact.dependencies())) throw invalid();
        var avatar = content.content().conversationExperience().avatarAttachmentKey();
        if (avatar == null && !artifact.attachments().isEmpty() || avatar != null && (artifact.attachments().size() != 1
                || !avatar.equals(artifact.attachments().getFirst().logicalKey()) || !"AGENT_AVATAR".equals(artifact.attachments().getFirst().purpose()))) throw invalid();
        if (avatar != null) io.saasforge.agent.core.definition.AgentAvatarMediaTypes.requireSupported(
                artifact.attachments().getFirst().contentType(), artifact.attachments().getFirst().sizeBytes());
        requireBindings(access, owner, artifact, snapshots, content.bindingSlots());
        var values = ArtifactBindingKeys.values(artifact, snapshots, content.bindingSlots().keySet());
        var selectedFiles = files == null ? Map.<String, io.saasforge.metadatarelease.core.model.TargetFileReference>of() : files;
        var nativeContent = files == null && avatar != null ? null : content.toContent(values, selectedFiles, owner);
        service.inspect(access.securityContext(), owner, content.code());
        return new Bound<>(owner, new Recipe(content, nativeContent, values, selectedFiles));
    }
    @Override protected void requireMaterialFiles(Bound<Recipe> bound, InstallationMaterial material) {
        var descriptors = material.files().values().stream().map(io.saasforge.metadatarelease.core.model.TargetFileReference::descriptor).toList();
        if (!descriptors.equals(material.artifact().attachments()) || bound.definition().nativeContent() == null) throw invalid();
    }
    private static io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request fileRequest(NativeMetadataOwner owner,
            InstallationMaterial material, String code, AgentReleaseContent content, boolean restoration) {
        return new io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request(owner, material.nativeReference(), code, content,
                restoration ? io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Operation.RESTORE
                        : io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Operation.INSTALL);
    }
    @Override protected String resourceDigest(ReleaseAccess access, InstallationMaterial material, Bound<Recipe> bound, boolean inspectResources) {
        var request = fileRequest(bound.owner(), material, bound.definition().content().code(), bound.definition().nativeContent(), false);
        return (inspectResources ? service.inspectResources(access.securityContext(), request, access.requireExecutionFence())
                : service.lockResources(access.securityContext(), request)).revisionDigest();
    }
    @Override protected State inspect(ReleaseAccess access, Bound<Recipe> bound) { return service.inspect(access.securityContext(), bound.owner(), bound.definition().content().code()); }
    @Override protected State lock(ReleaseAccess access, Prepared prepared) { return service.lock(access.securityContext(), prepared); }
    @Override protected State lockMaterial(ReleaseAccess access, InstallationMaterial material) {
        var bound = bound(access, material); return service.lockHead(access.securityContext(), bound.owner(), bound.definition().content().code());
    }
    private Definition definition(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions) {
        var bound = bound(access, material); var recipe = bound.definition();
        var skillRows = new LinkedHashMap<ArtifactRef, AgentSkillReleaseSnapshot>();
        var capabilityRows = new LinkedHashMap<ArtifactRef, AgentCapabilityVersion>();
        for (var reference : recipe.content().skills()) {
            var selected = dependency(material, reference, versions);
            var source = skills.export(access.securityContext(), selected.key().owner(), selected.key().resourceCode(), selected.versionId());
            if (!selected.resourceId().equals(source.release().definitionId()) || !selected.revision().equals(new NativeMetadataRevision.StateDigest(AgentSkillInstallationService.digest(source.release())))) throw invalid();
            skillRows.put(reference, source.release());
        }
        for (var binding : recipe.content().capabilities()) {
            var reference = binding.reference();
            var selected = dependency(material, reference, versions);
            var source = capabilities.export(access.securityContext(), selected.key().owner(), selected.key().resourceCode(), selected.versionId());
            if (!selected.resourceId().equals(source.version().capabilityId()) || !selected.revision().equals(new NativeMetadataRevision.StateDigest(AgentCapabilityInstallationService.digest(source.version())))) throw invalid();
            capabilityRows.put(reference, source.version());
        }
        return recipe.content().toDefinition(recipe.values(), recipe.files(), capabilityRows, skillRows, bound.owner());
    }
    @Override protected Publication<State> publishAgentMaterial(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions, Action action) {
        var bound = bound(access, material); var definition = definition(access, material, versions);
        var prepared = service.resume(access.securityContext(), bound.owner(), material.nativeReference(), definition,
                service.lockResources(access.securityContext(), fileRequest(bound.owner(), material, definition.code(), definition.content(), false)));
        var result = service.publish(access.securityContext(), prepared, inspect(access, bound), action.pinned() ? AgentPublicationDisposition.PINNED : AgentPublicationDisposition.CURRENT);
        return new Publication<>(result.release().id(), result.after());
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
        if (service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId).release().status() != AgentReleaseStatus.RETIRED) throw invalid();
    }
    @Override protected void requireWithdrawalState(ReleaseAccess access, InstallationMaterial material, String stateDigest) {
        var bound = bound(access, material);
        service.requireWithdrawalState(access.securityContext(), bound.owner(), bound.definition().content().code(), material.nativeReference(), stateDigest);
    }
    @Override protected void requirePublicationState(ReleaseAccess access, InstallationMaterial material, Long installedId, String stateDigest) {
        service.requirePublicationState(access.securityContext(), restorationPreparation(access, material, installedId), installedId, stateDigest);
    }
    @Override protected Projection projection(State state) {
        return new Projection(service.projection(state), state.root() == null || state.withdrawn() ? null : new AgentAuthorPresentation(state.root().name(), state.root().description()));
    }
    @Override protected boolean absent(Projection value) { return value.definition() == null; }
    @Override protected Long parentId(State state) { return state.root() == null ? null : state.root().id(); }
    @Override protected String nativeDigest(State state) { return AgentReleaseInstallationService.digest(state); }
    @Override protected String semanticDigest(Recipe recipe) {
        // Target deployment evidence remains outside portable release content.
        var fields = new LinkedHashMap<String, Object>(); fields.put("content", recipe.content());
        fields.put("nativeContent", recipe.nativeContent()); fields.put("files", recipe.files());
        return json.digestValue(fields);
    }
    @Override protected Prepared restorationPreparation(ReleaseAccess access, InstallationMaterial material, Long installedId) {
        var bound = bound(access, material);
        var source = service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId);
        return service.resume(access.securityContext(), bound.owner(), material.nativeReference(), source.definition(),
                service.lockResources(access.securityContext(), fileRequest(bound.owner(), material, source.definition().code(), source.definition().content(), false)));
    }
    @Override protected Projection beforeProjection(ReleaseAccess access, Prepared prepared, Long installedId) {
        return service.installationBeforeStateProjection(access.securityContext(), prepared, installedId);
    }
    @Override protected void validateRestoration(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired) {
        service.validateRestoration(access.securityContext(), prepared, installedId, current, desired.definition());
    }
    private static io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request restorationFileRequest(Prepared prepared,
            AgentReleaseInstallationService.Definition definition) {
        return new io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request(prepared.owner(), prepared.reference(),
                definition.code(), definition.content(), io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Operation.RESTORE);
    }
    @Override protected List<NativeDependency> restorationDependencies(ReleaseAccess access, Prepared prepared, Projection desired) {
        if (desired.definition() == null) return List.of();
        var result = new ArrayList<NativeDependency>();
        for (var dependency : desired.definition().capabilities())
            result.add(capabilityDependency(capabilities.exportActiveDependency(access.securityContext(), prepared.owner(), dependency.capabilityVersionId())));
        for (var dependency : desired.definition().skills())
            result.add(skillDependency(skills.exportActiveDependency(access.securityContext(), prepared.owner(), dependency.skillReleaseId())));
        return result.stream().sorted(Comparator.comparing(NativeDependency::key, ResourceKey.ORDER)
                .thenComparing(NativeDependency::versionId)).toList();
    }
    @Override protected String restorationDigest(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired, boolean inspectResources) {
        AgentReleaseResourcePort.Evidence evidence = null;
        if (desired.definition() != null) evidence = inspectResources ? service.inspectResources(access.securityContext(), restorationFileRequest(prepared, desired.definition()), access.requireExecutionFence())
                : service.lockResources(access.securityContext(), restorationFileRequest(prepared, desired.definition()));
        var facts = new LinkedHashMap<String, Object>(); facts.put("installedId", installedId); facts.put("desired", desired); facts.put("resources", evidence);
        return json.digestValue(facts);
    }
    @Override protected State restore(ReleaseAccess access, Prepared prepared, Long installedId, State current, Projection desired) {
        var evidence = desired.definition() == null ? null : service.lockResources(access.securityContext(), restorationFileRequest(prepared, desired.definition()));
        return service.restore(access.securityContext(), prepared, installedId, current,
                service.resumeRestoration(access.securityContext(), prepared, installedId, current, desired.definition(), evidence));
    }
    @Override protected Identity identity(ReleaseAccess access, InstallationMaterial material, Long installedId) {
        var bound = bound(access, material); var source = service.export(access.securityContext(), bound.owner(), bound.definition().content().code(), installedId);
        return new Identity(source.root().id(), source.release().id(), AgentReleaseInstallationService.digest(source.release()), semanticDigest(bound.definition()));
    }
    @Override protected void verifyPublication(ReleaseAccess access, InstallationMaterial material, NativeVersion installed, Map<ArtifactRef, NativeVersion> versions) {
        var bound = bound(access, material); var expected = definition(access, material, versions);
        var source = service.export(access.securityContext(), bound.owner(), expected.code(), installed.versionId());
        if (source.release().status() != AgentReleaseStatus.ACTIVE || !source.release().content().equals(expected.content())
                || !source.release().skillBindings().equals(expected.skills()) || !source.release().capabilityBindings().equals(expected.capabilities())) throw invalid();
    }
}
