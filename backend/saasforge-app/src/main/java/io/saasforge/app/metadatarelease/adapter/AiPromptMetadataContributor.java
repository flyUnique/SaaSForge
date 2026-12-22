package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.application.AiPromptInstallationService.Prepared;
import io.saasforge.ai.application.AiPromptInstallationService.Projection;
import io.saasforge.ai.application.AiPromptInstallationService.State;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import io.saasforge.ai.application.AiPromptInstallationService.Content;

/** Complete prompt and UseCase deployment through the shared owning-service application protocol. */
public final class AiPromptMetadataContributor extends AbstractOwnedMetadataContributor<Content, State, Prepared, Projection> {
    private final AiPromptInstallationService service;
    private final AiPromptPortableArtifactExporter exporter;
    private final ModelProfileBindingResolver models;
    private final PermissionBindingResolver permissions;
    private final TenantBindingResolver tenants;
    public AiPromptMetadataContributor(AiPromptInstallationService service, AiPromptPortableArtifactExporter exporter, InstallationMaterialRepository materials,
            AiModelProfileRegistry profiles, AiModelProfileCapabilityResolver capabilities, AiModelDeploymentRevisionPort deployments,
            IamPermissionBindingCatalog catalog, IamAuthenticationService authentication, IamAppRepository apps,
            PortableArtifactJson json, Clock clock, AiModelProfileCatalogRepository modelCatalog) {
        super(materials, json, clock); this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter);
        this.models = new ModelProfileBindingResolver(profiles, capabilities, deployments, modelCatalog); this.permissions = new PermissionBindingResolver(catalog);
        this.tenants = new TenantBindingResolver(authentication, apps);
    }
    public String resourceType() { return "AI_PROMPT"; }
    public int lockOrder() { return 90; }
    public MetadataTypeDescriptor descriptor() { return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
            MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED); }
    protected RuntimeImpact installedImpact(Projection before, Content proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(enabled(before), proposed.useCase().enabled()));
    }
    protected RuntimeImpact projectedImpact(Projection before, Projection proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(enabled(before), enabled(proposed)));
    }
    private static Boolean enabled(Projection value) {
        if (value.content() != null) return value.content().useCase().enabled();
        if (value.unpublishedConfiguration() != null) return value.unpublishedConfiguration().definition().enabled();
        return null;
    }

    public void authorize(ReleaseAccess access) { if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("ai:use-case:publish")) throw invalid(); }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef source) { return exporter.exportDependency(access, source); }
    protected Bound<Content> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        var content = read(access, artifact); var owner = owner(access, artifact, snapshots); requireBindings(access, owner, content, artifact, snapshots);
        var definition = content.toDefinition(ArtifactBindingKeys.values(artifact, snapshots, content.bindingSlots().keySet()));
        service.validateDefinition(access.securityContext(), owner, definition); return new Bound<>(owner, definition);
    }
    protected Prepared nativePreparation(ReleaseAccess access, InstallationMaterial material, Bound<Content> bound) {
        return service.prepare(access.securityContext(), bound.owner(), material.nativeReference(), bound.definition());
    }
    protected State inspect(ReleaseAccess access, Bound<Content> bound) { return service.inspect(access.securityContext(), bound.owner(), bound.definition().useCase().useCaseCode()); }
    protected State lock(ReleaseAccess access, Prepared prepared) { return service.lock(access.securityContext(), prepared); }
    protected Publication<State> publish(ReleaseAccess access, Prepared prepared, State expected) {
        var applied = service.publish(access.securityContext(), prepared, expected); return new Publication<>(applied.prompt().id(), applied.after());
    }
    protected Projection projection(State state) { return service.projection(state); }
    protected boolean absent(Projection projection) { return projection.content() == null; }
    protected Long parentId(State state) { return state.useCase() == null ? null : state.useCase().id(); }
    protected String nativeDigest(State state) { return service.stateDigest(state); }
    protected String semanticDigest(Content definition) { return service.contentDigest(definition); }
    protected Projection beforeProjection(ReleaseAccess access, Prepared prepared, Long id) { return service.installationBeforeProjection(access.securityContext(), prepared, id); }
    protected void validateRestoration(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { service.validateRestoration(access.securityContext(), prepared, id, current, desired); }
    protected State restore(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { return service.restore(access.securityContext(), prepared, id, current, desired); }
    protected Identity identity(ReleaseAccess access, InstallationMaterial material, Long id) {
        var source = service.export(access.securityContext(), material.owner(), material.artifact().ref().key().resourceCode(), id);
        return new Identity(source.currentUseCase().id(), id, AiPromptInstallationService.digest(List.of(source.prompt(), source.currentUseCase())), service.contentDigest(source.content()));
    }
    private void requireBindings(ReleaseAccess access,NativeMetadataOwner owner,AiPromptPortableContent content,PortableArtifact artifact,Map<String,BindingSnapshot> snapshots){
        var slots=new java.util.LinkedHashMap<>(content.bindingSlots().entrySet().stream().collect(Collectors.toMap(
                entry -> ArtifactBindingKeys.logicalKey(artifact.ref(),entry.getKey()), Map.Entry::getValue)));
        if(owner.scope().equals(MetadataScope.TENANT)) slots.put(InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey(),BindingValue.Kind.TENANT);
        if(!slots.keySet().equals(snapshots.keySet()) || artifact.environmentRequirements().size()!=slots.size()
                || !slots.keySet().equals(artifact.environmentRequirements().stream().map(value->value.logicalKey()).collect(Collectors.toSet()))) throw invalidArtifact();
        var scope=new BindingScope(access,owner,"metadata-release:binding:read");
        for(var requirement:artifact.environmentRequirements()){
            var snapshot=snapshots.get(requirement.logicalKey());if(!requirement.kind().equals(slots.get(requirement.logicalKey()).name())
                    || snapshot.value().kind()!=slots.get(requirement.logicalKey()) || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw invalidArtifact();
            var current=switch(snapshot.value().kind()) {
                case MODEL_PROFILE -> {
                    requirePromptModelContract(content,requirement);
                    yield models.resolve(scope,requirement,snapshot.value());
                }
                case PERMISSION -> permissions.resolve(scope,requirement,snapshot.value());
                case TENANT -> {
                    if(!requirement.equals(InstallationOwnerResolver.tenantRequirement(artifact.ref().key()))) throw invalidArtifact();
                    yield tenants.resolve(new BindingScope(access,new NativeMetadataOwner(MetadataScope.APP,access.appId(),null),"metadata-release:binding:read"),requirement,snapshot.value());
                }
                default -> throw invalidArtifact();
            };
            if(!current.equals(snapshot.target())) throw invalidArtifact();
        }
    }
    private static void requirePromptModelContract(AiPromptPortableContent content,io.saasforge.metadatarelease.core.model.EnvironmentRequirement requirement){
        var contract=AiPromptInstallationService.decode(requirement.contractJson(),tools.jackson.databind.JsonNode.class);
        if(!contract.path("inputModalities").isArray() || !contract.path("requiredCapabilities").isArray()
                || !contract.path("minimumOutputTokens").isIntegralNumber() || !contract.path("minimumOutputTokens").canConvertToInt()
                || contract.path("minimumOutputTokens").intValue()<content.prompt().maxOutputTokens()) throw invalidArtifact();
        boolean text=false;for(var value:contract.path("inputModalities")) if(value.isTextual() && value.textValue().equals("TEXT")) text=true;
        boolean multiMessage=false;for(var value:contract.path("requiredCapabilities")) if(value.isTextual() && value.textValue().equals("MULTI_MESSAGE")) multiMessage=true;
        if(!text || !multiMessage) throw invalidArtifact();
    }
    private AiPromptPortableContent read(ReleaseAccess access,PortableArtifact artifact){
        var source=artifact.ref();var key=source.key();if(!resourceType().equals(key.resourceType()) || !Set.of("APP","TENANT").contains(key.metadataScope())
                || !access.appCode().equals(key.appCode()) || artifact.schemaVersion()!=1 || !artifact.dependencies().isEmpty() || !artifact.capabilities().isEmpty() || !artifact.attachments().isEmpty()
                || !json.artifactDigest(key,source.originDomain(),source.version(),1,artifact.payloadJson(),artifact.dependencies(),artifact.environmentRequirements(),artifact.capabilities(),artifact.attachments()).equals(source.portableDigest())) throw invalidArtifact();
        var content=AiPromptPortableContent.decode(artifact.payloadJson());if(!key.resourceCode().equals(content.useCaseCode())) throw invalidArtifact();return content;
    }
    private static NativeMetadataOwner owner(ReleaseAccess access,PortableArtifact artifact,Map<String,BindingSnapshot> bindings){
        if(artifact.ref().key().metadataScope().equals("APP")) return new NativeMetadataOwner(MetadataScope.APP,access.appId(),null);
        var snapshot=bindings.get(InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey());
        if(snapshot==null || !(snapshot.value() instanceof BindingValue.Tenant tenant)) throw invalidArtifact();return new NativeMetadataOwner(MetadataScope.TENANT,access.appId(),tenant.tenantId());
    }
    private static IllegalArgumentException invalidArtifact() { return new IllegalArgumentException("AI_PROMPT_RELEASE_INVALID"); }
}
