package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Frozen native content and qualified logical dependencies; runtime threads and execution facts stay local. */
public final class AgentReleasePortableArtifactExporter implements ReleaseFileSourceProvider {
    private final AgentReleaseInstallationService service;
    private final AgentCapabilityRepository capabilities;
    private final AgentSkillReleaseRepository skills;
    private final AgentSkillPortableArtifactExporter skillExporter;
    private final AgentCapabilityPortableArtifactExporter capabilityExporter;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final AiModelProfileRegistry models;
    private final AgentModelProfileCompatibilityPort modelCompatibility;
    private final AgentReleaseAvatarSourcePort avatars;
    private final PortableArtifactJson json;

    public AgentReleasePortableArtifactExporter(AgentReleaseInstallationService service, AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skills, AgentSkillPortableArtifactExporter skillExporter,
            AgentCapabilityPortableArtifactExporter capabilityExporter, IamAuthenticationService authentication,
            AiModelProfileRegistry models, AgentModelProfileCompatibilityPort modelCompatibility,
            AgentReleaseAvatarSourcePort avatars, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service);
        this.capabilities = Objects.requireNonNull(capabilities);
        this.skills = Objects.requireNonNull(skills);
        this.skillExporter = Objects.requireNonNull(skillExporter);
        this.capabilityExporter = Objects.requireNonNull(capabilityExporter);
        this.owners = new OwnedMetadataSourceOwnerResolver(authentication);
        this.models = Objects.requireNonNull(models);
        this.modelCompatibility = Objects.requireNonNull(modelCompatibility);
        this.avatars = Objects.requireNonNull(avatars);
        this.json = Objects.requireNonNull(json);
    }

    @Override public String resourceType() { return "AGENT_RELEASE"; }

    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key());
        var owner = owners.resolve(access, request.key());
        return artifact(access, owner, request.key(), request.originDomain(),
                service.export(access.securityContext(), owner, request.key().resourceCode(), request.localVersionId()));
    }

    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        var owner = owners.resolve(access, reference.key());
        var result = artifact(access, owner, reference.key(), reference.originDomain(), source(access, reference));
        if (!result.ref().equals(reference)) throw invalid();
        return result;
    }

    @Override public SourceFile resolveSource(ReleaseAccess access, ArtifactRef reference, String logicalKey) {
        if (!"agent.release.avatar".equals(logicalKey)) throw invalid();
        var artifact = exportDependency(access, reference);
        var selected = avatar(access, source(access, reference));
        if (selected == null || !artifact.attachments().equals(List.of(selected.descriptor()))) throw invalid();
        return selected;
    }

    private AgentReleaseInstallationService.Source source(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid();
        int ordinal;
        try { ordinal = Integer.parseInt(reference.version()); }
        catch (NumberFormatException failure) { throw invalid(); }
        return service.exportVersion(access.securityContext(), owners.resolve(access, reference.key()), reference.key().resourceCode(), ordinal);
    }

    private PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, ArtifactKey key, String origin,
            AgentReleaseInstallationService.Source source) {
        if (!source.root().code().equals(key.resourceCode())
                || !source.release().scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()))) throw invalid();
        var graph = new AgentPortableSourceGraph();
        var capabilityRefs = new LinkedHashMap<Long, ArtifactRef>();
        var skillRefs = new LinkedHashMap<Long, ArtifactRef>();
        for (var dependency : source.definition().capabilities()) {
            var row = capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(source.release().scope()), dependency.capabilityVersionId()).orElseThrow(AgentReleasePortableArtifactExporter::invalid);
            AgentPortableReferences.requireScope(owner, row.scope());
            if (!row.ref().equals(dependency.capabilityRef())) throw invalid();
            var childOwner = nativeOwner(row.scope());
            var childKey = owners.key(access, childOwner, "AGENT_CAPABILITY", row.ref().capabilityCode());
            capabilityRefs.put(row.id(), capabilityExporter.artifact(access, childOwner, childKey, origin,
                    capabilityExporter.nativeSource(access, childOwner, childKey.resourceCode(), row.id()), graph).ref());
        }
        for (var dependency : source.definition().skills()) {
            var row = skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(source.release().scope()), dependency.skillReleaseId()).orElseThrow(AgentReleasePortableArtifactExporter::invalid);
            AgentPortableReferences.requireScope(owner, row.scope());
            if (row.releaseNo() != dependency.skillRef().releaseNo()) throw invalid();
            var childOwner = nativeOwner(row.scope());
            var childKey = owners.key(access, childOwner, "AGENT_SKILL_RELEASE", dependency.skillRef().skillCode());
            skillRefs.put(row.id(), skillExporter.artifact(access, childOwner, childKey, origin,
                    skillExporter.nativeSource(access, childOwner, childKey.resourceCode(), row.id()), graph).ref());
        }
        var file = avatar(access, source);
        var content = AgentReleasePortableContent.from(source.definition(), capabilityRefs, skillRefs,
                file == null ? null : file.descriptor().logicalKey());
        List<EnvironmentRequirement> requirements = new ArrayList<>();
        var required = EnumSet.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.NATIVE_TOOL_CALLING, AiProviderCapability.STRUCTURED_OUTPUT);
        source.definition().content().requiredProviderCapabilities().forEach(value -> required.add(AiProviderCapability.valueOf(value)));
        modelCompatibility.requireCompatible(access.securityContext(), source.definition().content());
        var profile = models.resolve(access.appId(), source.definition().content().modelProfileCode());
        if (!profile.code().equals(source.definition().content().modelProfileCode())) throw invalid();
        requirement(requirements, content.content().modelLogicalKey(), "MODEL_PROFILE", Map.of("schemaVersion", 1,
                "inputModalities", profile.inputModalities().stream().map(Enum::name).sorted().toList(),
                "requiredCapabilities", required.stream().map(Enum::name).sorted().toList(),
                "minimumInputTokens", profile.maxInputTokens(), "minimumOutputTokens", profile.maxOutputTokens()));
        if (owner.scope().equals(MetadataScope.TENANT)) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
        var attachments = file == null ? List.<PortableAttachment>of() : List.of(file.descriptor());
        var payload = AgentReleasePortableContent.encode(content);
        var version = Integer.toString(source.release().releaseNo());
        requirements = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
            var digest = json.artifactDigest(key, origin, version, 1, payload, content.dependencies(), requirements, List.of(), attachments);
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, content.dependencies(), requirements, List.of(), attachments);
    }

    private SourceFile avatar(ReleaseAccess access, AgentReleaseInstallationService.Source source) {
        if (source.definition().content().conversationExperience().avatarFileId() == null) return null;
        var selected = Objects.requireNonNull(avatars.describe(access, source));
        if (!selected.descriptor().logicalKey().equals("agent.release.avatar") || !selected.descriptor().purpose().equals("AGENT_AVATAR")
                || !io.saasforge.agent.core.definition.AgentAvatarMediaTypes.supports(selected.descriptor().contentType())) throw invalid();
        return selected;
    }

    private void requirement(List<EnvironmentRequirement> target, String key, String kind, Map<String, ?> contract) {
        var value = json.canonicalJson(contract);
        target.add(new EnvironmentRequirement(key, kind, value, json.digest(value)));
    }
    private static NativeMetadataOwner nativeOwner(MetadataOwner scope) {
        return new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.TENANT) ? MetadataScope.TENANT : MetadataScope.APP, scope.appId(), scope.tenantId());
    }
    private static void requireKey(ArtifactKey key) {
        if (!key.resourceType().equals("AGENT_RELEASE") || !Set.of("APP", "TENANT").contains(key.metadataScope())) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_RELEASE_SOURCE_INVALID"); }
}
