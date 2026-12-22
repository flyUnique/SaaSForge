package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Exact source selection and one bounded, memoized cross-family portable dependency graph. */
public final class AgentSkillPortableArtifactExporter {
    private final AgentSkillInstallationService service;
    private final AgentSkillReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final AgentCapabilityPortableArtifactExporter capabilityExporter;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final OwnedSourcePermissionRequirements permissions;
    private final AgentMcpConnectionRepository connections;
    private final MetadataOwnerAuthorizationPort authority;
    private final PortableArtifactJson json;
    public AgentSkillPortableArtifactExporter(AgentSkillInstallationService service, AgentSkillReleaseRepository releases, AgentCapabilityRepository capabilities,
            AgentCapabilityPortableArtifactExporter capabilityExporter, IamAuthenticationService authentication, IamPermissionBindingCatalog permissions,
            AgentMcpConnectionRepository connections, MetadataOwnerAuthorizationPort authority, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.releases = Objects.requireNonNull(releases); this.capabilities = Objects.requireNonNull(capabilities);
        this.capabilityExporter = Objects.requireNonNull(capabilityExporter); this.owners = new OwnedMetadataSourceOwnerResolver(authentication);
        this.permissions = new OwnedSourcePermissionRequirements(permissions, json); this.connections = Objects.requireNonNull(connections);
        this.authority = Objects.requireNonNull(authority); this.json = Objects.requireNonNull(json);
    }
    AgentSkillInstallationService.Source nativeSource(ReleaseAccess access, NativeMetadataOwner owner, String code, Long id) {
        return service.export(access.securityContext(), owner, code, id);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key()); var owner = owners.resolve(access, request.key());
        return artifact(access, owner, request.key(), request.originDomain(), service.export(access.securityContext(), owner, request.key().resourceCode(), request.localVersionId()), new AgentPortableSourceGraph());
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key()); var owner = owners.resolve(access, reference.key()); int ordinal;
        try { if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid(); ordinal = Integer.parseInt(reference.version()); }
        catch (NumberFormatException failure) { throw invalid(); }
        var artifact = artifact(access, owner, reference.key(), reference.originDomain(), service.exportVersion(access.securityContext(), owner, reference.key().resourceCode(), ordinal), new AgentPortableSourceGraph());
        if (!artifact.ref().equals(reference)) throw invalid(); return artifact;
    }
    PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, ArtifactKey key, String origin,
            AgentSkillInstallationService.Source source, AgentPortableSourceGraph graph) {
        if (!source.release().scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId())) || !source.root().code().equals(key.resourceCode())) throw invalid();
        var cached = graph.cached("AGENT_SKILL_RELEASE", source.release().id(), key, origin); if (cached != null) return cached;
        graph.enter("AGENT_SKILL_RELEASE", source.release().id());
        try {
            var skillRefs = new LinkedHashMap<Long, ArtifactRef>(); var capRefs = new LinkedHashMap<Long, ArtifactRef>();
            for (var dependency : source.definition().skills()) {
                var row = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(source.release().scope()), dependency.skillReleaseId()).orElseThrow(AgentSkillPortableArtifactExporter::invalid);
                AgentPortableReferences.requireScope(owner, row.scope());
                if (row.releaseNo() != dependency.skillRef().releaseNo()) throw invalid();
                var childOwner = nativeOwner(row.scope()); var childKey = owners.key(access, childOwner, "AGENT_SKILL_RELEASE", dependency.skillRef().skillCode());
                skillRefs.put(row.id(), artifact(access, childOwner, childKey, origin, service.export(access.securityContext(), childOwner, childKey.resourceCode(), row.id()), graph).ref());
            }
            for (var dependency : source.definition().capabilities()) {
                var row = capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(source.release().scope()), dependency.capabilityVersionId()).orElseThrow(AgentSkillPortableArtifactExporter::invalid);
                AgentPortableReferences.requireScope(owner, row.scope()); if (!row.ref().equals(dependency.capabilityRef())) throw invalid();
                var childOwner = nativeOwner(row.scope()); var childKey = owners.key(access, childOwner, "AGENT_CAPABILITY", row.ref().capabilityCode());
                capRefs.put(row.id(), capabilityExporter.artifact(access, childOwner, childKey, origin,
                        capabilitySource(access, childOwner, childKey.resourceCode(), row.id()), graph).ref());
            }
            var content = AgentSkillPortableContent.from(source.definition(), skillRefs, capRefs); List<EnvironmentRequirement> requirements = new ArrayList<>();
            var references = AgentSkillExternalReference.parse(source.definition().content().resourceRefs());
            for (int index = 0; index < references.size(); index++) {
                if (!owner.scope().equals(MetadataScope.TENANT)) throw invalid();
                var allowed = authority.requireAllowed(access.securityContext(), owner, "agent:mcp:read"); if (!allowed.owner().equals(owner)) throw invalid();
                var reference = references.get(index); var scope = source.release().scope();
                var connection = connections.findByCode(scope, reference.connectionCode()).filter(row -> row.scope().equals(scope) && row.status() == AgentMcpConnectionStatus.ACTIVE).orElseThrow(AgentSkillPortableArtifactExporter::invalid);
                var snapshot = connections.findLatestDiscovery(scope, connection.id()).filter(row -> row.scope().equals(scope) && row.connectionId().equals(connection.id())
                        && row.discoveryStatus() == AgentMcpDiscoveryStatus.SUCCEEDED && row.connectionVersionNo() != null && row.connectionVersionNo() == connection.versionNo()).orElseThrow(AgentSkillPortableArtifactExporter::invalid);
                var type = switch (reference.type()) { case MCP_RESOURCE -> AgentMcpMemberSchemas.MemberType.RESOURCE; case MCP_RESOURCE_TEMPLATE -> AgentMcpMemberSchemas.MemberType.RESOURCE_TEMPLATE; case MCP_PROMPT -> AgentMcpMemberSchemas.MemberType.PROMPT; };
                var member = AgentMcpMemberSchemas.require(snapshot, type, reference.target());
                AgentMcpMemberSchemas.validateArguments(member, type, reference.arguments());
                var contract = json.canonicalJson(Map.of("schemaVersion", 1, "memberSchemaDigest", AgentMcpMemberSchemas.schemaDigest(member, type)));
                requirements.add(new EnvironmentRequirement(AgentSkillPortableContent.resourceKey(index), reference.type().name(), contract, json.digest(contract)));
            }
            var nativePermissions = source.definition().content().applicability().get("requiredPermissions");
            if (nativePermissions != null) for (int index = 0; index < nativePermissions.size(); index++) requirements.add(permissions.requirement(owner, AgentSkillPortableContent.permissionKey(index), nativePermissions.get(index).textValue()));
            if (owner.scope().equals(MetadataScope.TENANT)) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
            var payload = AgentSkillPortableContent.encode(content); var version = Integer.toString(source.release().releaseNo());
            requirements = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
            var digest = json.artifactDigest(key, origin, version, 1, payload, content.dependencies(), requirements, List.of(), List.of());
            return graph.complete("AGENT_SKILL_RELEASE", source.release().id(), new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, content.dependencies(), requirements, List.of(), List.of()));
        } finally { graph.exit("AGENT_SKILL_RELEASE", source.release().id()); }
    }
    private io.saasforge.agent.application.capability.AgentCapabilityInstallationService.Source capabilitySource(ReleaseAccess access, NativeMetadataOwner owner, String code, Long id) {
        return capabilityExporter.nativeSource(access, owner, code, id);
    }
    private static NativeMetadataOwner nativeOwner(MetadataOwner scope) { return new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.TENANT) ? MetadataScope.TENANT : MetadataScope.APP, scope.appId(), scope.tenantId()); }
    private static void requireKey(ArtifactKey key) { if (!key.resourceType().equals("AGENT_SKILL_RELEASE") || !Set.of("APP", "TENANT").contains(key.metadataScope())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_SKILL_SOURCE_INVALID"); }
}
