package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas;
import io.saasforge.agent.application.mcp.AgentMcpToolSchemas;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Exact native source history with bounded compensation closure and explicit target requirements. */
public final class AgentCapabilityPortableArtifactExporter {
    private final AgentCapabilityInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final AgentCapabilityRepository repository;
    private final OwnedSourcePermissionRequirements permissions;
    private final AgentMcpConnectionRepository connections;
    private final PortableArtifactJson json;
    public AgentCapabilityPortableArtifactExporter(AgentCapabilityInstallationService service, IamAuthenticationService authentication,
            AgentCapabilityRepository repository, IamPermissionBindingCatalog permissions, AgentMcpConnectionRepository connections, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.owners = new OwnedMetadataSourceOwnerResolver(authentication);
        this.connections = Objects.requireNonNull(connections);
        this.repository = Objects.requireNonNull(repository); this.permissions = new OwnedSourcePermissionRequirements(permissions, json); this.json = Objects.requireNonNull(json);
    }
    AgentCapabilityInstallationService.Source nativeSource(ReleaseAccess access, NativeMetadataOwner owner, String code, Long id) {
        return service.export(access.securityContext(), owner, code, id);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key()); var owner = owners.resolve(access, request.key());
        return artifact(access, owner, request.key(), request.originDomain(), service.export(access.securityContext(), owner,
                request.key().resourceCode(), request.localVersionId()), new AgentPortableSourceGraph());
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key()); var owner = owners.resolve(access, reference.key());
        int ordinal;
        try { if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid(); ordinal = Integer.parseInt(reference.version()); }
        catch (NumberFormatException failure) { throw invalid(); }
        var artifact = artifact(access, owner, reference.key(), reference.originDomain(), service.exportVersion(access.securityContext(), owner,
                reference.key().resourceCode(), ordinal), new AgentPortableSourceGraph());
        if (!artifact.ref().equals(reference)) throw invalid();
        return artifact;
    }
    PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, ArtifactKey key, String origin,
            AgentCapabilityInstallationService.Source source, AgentPortableSourceGraph graph) {
        if (!source.version().scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId())) || !source.root().code().equals(key.resourceCode())
                ) throw invalid();
        var cached = graph.cached("AGENT_CAPABILITY", source.version().id(), key, origin); if (cached != null) return cached;
        graph.enter("AGENT_CAPABILITY", source.version().id());
        try {
            ArtifactRef compensation = null; var spec = source.definition().specification();
            if (spec.compensationCapabilityVersionId() != null) {
                var row = repository.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(source.version().scope()), spec.compensationCapabilityVersionId()).orElseThrow(AgentCapabilityPortableArtifactExporter::invalid);
                if (!row.scope().appId().equals(owner.appId()) || row.scope().tenantId() != null && !row.scope().tenantId().equals(owner.tenantId())) throw invalid();
                var childOwner = new NativeMetadataOwner(row.scope().tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, row.scope().appId(), row.scope().tenantId());
                var childKey = owners.key(access, childOwner, "AGENT_CAPABILITY", row.ref().capabilityCode());
                compensation = artifact(access, childOwner, childKey, origin, service.export(access.securityContext(), childOwner,
                        childKey.resourceCode(), row.id()), graph).ref();
            }
            List<EnvironmentRequirement> requirements = new ArrayList<>();
            var portableDefinition = source.definition();
            if (spec.executionTarget() == AgentCapabilityExecutionTarget.MCP) {
                if (!owner.scope().equals(MetadataScope.TENANT)) throw invalid();
                var binding = AgentMcpCapabilitySchemas.binding(spec);
                var snapshot = connections.findDiscoveryById(source.version().scope(), binding.connectionId(), binding.snapshotId())
                        .filter(row -> row.scope().equals(source.version().scope())).orElseThrow(AgentCapabilityPortableArtifactExporter::invalid);
                var tool = AgentMcpCapabilitySchemas.verify(spec, snapshot);
                var neutral = new AgentCapabilitySpecification(spec.executionTarget(), tool.get("inputSchema"), spec.outputSchema(), spec.dataClassification(),
                        spec.requiredPermissions(), spec.allowedPrincipalTypes(), spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(),
                        spec.minimumApprovalMode(), spec.idempotencyMode(), spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(), spec.maxInputBytes(), spec.maxOutputBytes(), spec.compensationCapabilityVersionId());
                portableDefinition = new AgentCapabilityInstallationService.Definition(source.definition().code(), source.definition().name(), source.definition().kind(), neutral);
                var contract = json.canonicalJson(Map.of("schemaVersion", 1, "memberSchemaDigest", AgentMcpToolSchemas.toolSchemaDigest(tool)));
                requirements.add(new EnvironmentRequirement("agent.capability.mcp.tool", "MCP_TOOL", contract, json.digest(contract)));
            } else if (spec.executionTarget() == AgentCapabilityExecutionTarget.LOCAL_TRUSTED) {
                var contract = json.canonicalJson(Map.of("schemaVersion", 1, "capabilityCode", source.version().ref().capabilityCode(),
                        "inputSchemaDigest", AgentCanonicalJson.sha256Hex(spec.inputSchema()),
                        "outputSchemaDigest", AgentCanonicalJson.sha256Hex(spec.outputSchema())));
                requirements.add(new EnvironmentRequirement("agent.capability.executor", "CODE_EXECUTOR", contract, json.digest(contract)));
            } else throw new IllegalArgumentException("AGENT_CAPABILITY_DEPLOYMENT_PROJECTION_REQUIRED");
            var content = AgentCapabilityPortableContent.from(portableDefinition, compensation);
            var permissionCodes = spec.requiredPermissions().stream().sorted().toList();
            for (int index = 0; index < permissionCodes.size(); index++) {
                requirements.add(permissions.requirement(owner, AgentCapabilityPortableContent.permissionKey(index), permissionCodes.get(index)));
            }
            if (owner.scope().equals(MetadataScope.TENANT)) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
            var payload = AgentCapabilityPortableContent.encode(content); var version = Integer.toString(source.version().ref().capabilityVersion());
            requirements = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
            var digest = json.artifactDigest(key, origin, version, 1, payload, content.dependencies(), requirements, List.of(), List.of());
            return graph.complete("AGENT_CAPABILITY", source.version().id(), new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, content.dependencies(), requirements, List.of(), List.of()));
        } finally { graph.exit("AGENT_CAPABILITY", source.version().id()); }
    }
    private static void requireKey(ArtifactKey key) {
        if (!key.resourceType().equals("AGENT_CAPABILITY") || !Set.of("APP", "TENANT").contains(key.metadataScope())) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_CAPABILITY_SOURCE_INVALID"); }
}
