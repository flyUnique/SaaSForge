package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseAttachmentLimits;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Immutable technical input to owned-module preparation, outside author history and runtime selectors. */
public record InstallationMaterial(
        @JsonSerialize(using = ToStringSerializer.class) Long id,
        @JsonSerialize(using = ToStringSerializer.class) Long appId,
        @JsonSerialize(using = ToStringSerializer.class) Long operationTenantId,
        @JsonSerialize(using = ToStringSerializer.class) Long installationId,
        long planRevision,
        PortableArtifact artifact,
        NativeMetadataOwner owner,
        Map<ArtifactRef,PreparedArtifact.Reference> dependencies,
        Map<String,BindingSnapshot> bindings,
        Map<String,TargetFileReference> files,
        ReleaseActor requestedBy,
        ReleaseActor preparedBy,
        Instant createdAt,
        String materialDigest
) {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();

    public InstallationMaterial {
        id = ReleaseModelRules.positive(id,"materialId");
        appId = ReleaseModelRules.positive(appId,"appId");
        operationTenantId = ReleaseModelRules.positive(operationTenantId,"operationTenantId");
        installationId = ReleaseModelRules.positive(installationId,"installationId");
        if (planRevision <= 0) throw new IllegalArgumentException("RELEASE_MATERIAL_REVISION_INVALID");
        Objects.requireNonNull(artifact,"artifact");
        Objects.requireNonNull(owner,"owner");
        if (!artifact.ref().key().metadataScope().equals(owner.scope().name()) || (owner.appId() != null && !appId.equals(owner.appId())))
            throw new IllegalArgumentException("RELEASE_MATERIAL_OWNER_MISMATCH");
        String actual = JSON.artifactDigest(artifact.ref().key(),artifact.ref().originDomain(),artifact.ref().version(),artifact.schemaVersion(),
                artifact.payloadJson(),artifact.dependencies(),artifact.environmentRequirements(),artifact.capabilities(),artifact.attachments());
        if (!actual.equals(artifact.ref().portableDigest())) throw new IllegalArgumentException("RELEASE_ARTIFACT_DIGEST_MISMATCH");
        ReleaseAttachmentLimits.defaults().validateArtifacts(List.of(artifact));
        dependencies = ReleaseModelRules.immutableMap(dependencies,"dependencies");
        if (!dependencies.keySet().equals(Set.copyOf(artifact.dependencies())))
            throw new IllegalArgumentException("RELEASE_MATERIAL_DEPENDENCY_SET_MISMATCH");
        for (var entry : dependencies.entrySet()) {
            var reference = entry.getValue();
            if (!entry.getKey().equals(reference.source()) || !installationId.equals(reference.installationId()) || planRevision != reference.planRevision()
                    || (reference.owner().appId() != null && !appId.equals(reference.owner().appId())))
                throw new IllegalArgumentException("RELEASE_MATERIAL_DEPENDENCY_SCOPE_MISMATCH");
        }
        bindings = ReleaseModelRules.immutableMap(bindings,"bindings");
        var requirements = artifact.environmentRequirements().stream().collect(Collectors.toMap(EnvironmentRequirement::logicalKey,value -> value));
        if (!bindings.keySet().equals(requirements.keySet())) throw new IllegalArgumentException("RELEASE_MATERIAL_BINDING_SET_MISMATCH");
        for (var entry : bindings.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().logicalKey())
                    || !requirements.get(entry.getKey()).kind().equals(entry.getValue().value().kind().name()))
                throw new IllegalArgumentException("RELEASE_MATERIAL_BINDING_KIND_MISMATCH");
        }
        files = ReleaseModelRules.immutableMap(files,"files");
        var descriptors = artifact.attachments().stream().collect(Collectors.toMap(PortableAttachment::logicalKey,value -> value));
        if (!files.keySet().equals(descriptors.keySet())) throw new IllegalArgumentException("RELEASE_MATERIAL_ATTACHMENT_SET_MISMATCH");
        for (var entry : files.entrySet()) {
            var file = entry.getValue();
            if (!file.sourceAppId().equals(appId) || !file.descriptor().equals(descriptors.get(entry.getKey()))
                    || (owner.tenantId() != null && !owner.tenantId().equals(file.tenantId()))
                    || (owner.tenantId() == null && !operationTenantId.equals(file.tenantId())))
                throw new IllegalArgumentException("RELEASE_MATERIAL_FILE_OWNER_MISMATCH");
        }
        Objects.requireNonNull(requestedBy,"requestedBy");
        Objects.requireNonNull(preparedBy,"preparedBy");
        if (requestedBy.type() != PrincipalType.SYS_USER || !Set.of(PrincipalType.SYS_USER,PrincipalType.SYSTEM).contains(preparedBy.type()))
            throw new IllegalArgumentException("RELEASE_MATERIAL_ACTOR_INVALID");
        Objects.requireNonNull(createdAt,"createdAt");
        materialDigest = ReleaseModelRules.digest(materialDigest,"materialDigest");
        if (!digest(id,appId,operationTenantId,installationId,planRevision,artifact,owner,dependencies,bindings,files,requestedBy,preparedBy,createdAt).equals(materialDigest))
            throw new IllegalArgumentException("RELEASE_MATERIAL_DIGEST_MISMATCH");
    }

    public static InstallationMaterial create(Long id,Long appId,Long operationTenantId,Long installationId,long revision,
            PortableArtifact artifact,NativeMetadataOwner owner,Map<ArtifactRef,PreparedArtifact.Reference> dependencies,
            Map<String,BindingSnapshot> bindings,Map<String,TargetFileReference> files,ReleaseActor requestedBy,ReleaseActor preparedBy,Instant createdAt) {
        return new InstallationMaterial(id,appId,operationTenantId,installationId,revision,artifact,owner,dependencies,bindings,files,requestedBy,preparedBy,createdAt,
                digest(id,appId,operationTenantId,installationId,revision,artifact,owner,dependencies,bindings,files,requestedBy,preparedBy,createdAt));
    }

    public NativeInstallationReference nativeReference() { return new NativeInstallationReference(installationId,planRevision,materialDigest); }
    public String dependenciesDigest() { return JSON.digestValue(dependencyReferences(dependencies)); }
    public String bindingDigest() { return JSON.digestValue(bindings); }
    public String filesDigest() { return JSON.digestValue(files); }

    private static String digest(Long id,Long app,Long tenant,Long installation,long revision,PortableArtifact artifact,NativeMetadataOwner owner,
            Map<ArtifactRef,PreparedArtifact.Reference> dependencies,Map<String,BindingSnapshot> bindings,Map<String,TargetFileReference> files,
            ReleaseActor requester,ReleaseActor executor,Instant time) {
        Map<String,Object> input = new LinkedHashMap<>();
        input.put("materialId",id); input.put("appId",app); input.put("operationTenantId",tenant);
        input.put("installationId",installation); input.put("planRevision",revision); input.put("artifact",artifact); input.put("owner",owner);
        input.put("dependencies",dependencyReferences(dependencies)); input.put("bindings",bindings); input.put("files",files);
        input.put("requestedBy",requester); input.put("preparedBy",executor); input.put("createdAt",time);
        return JSON.digestValue(input);
    }

    private static List<PreparedArtifact.Reference> dependencyReferences(Map<ArtifactRef,PreparedArtifact.Reference> dependencies) {
        return dependencies.values().stream().sorted(java.util.Comparator.comparing(PreparedArtifact.Reference::source,ArtifactRef.IDENTITY_COMPARATOR)).toList();
    }
}
