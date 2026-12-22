package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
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

/** Logical policy identity includes its pinned target family/owner/code/version, never a source native ID. */
public final class AgentPolicyPortableArtifactExporter {
    private final AgentPolicyInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final AgentReleaseRepository releases;
    private final AgentDefinitionRepository definitions;
    private final AgentCapabilityRepository capabilities;
    private final MetadataOwnerAuthorizationPort authority;
    private final PortableArtifactJson json;
    public AgentPolicyPortableArtifactExporter(AgentPolicyInstallationService service, IamAuthenticationService authentication, AgentReleaseRepository releases,
            AgentDefinitionRepository definitions, AgentCapabilityRepository capabilities, MetadataOwnerAuthorizationPort authority, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.owners = new OwnedMetadataSourceOwnerResolver(authentication); this.releases = Objects.requireNonNull(releases);
        this.definitions = Objects.requireNonNull(definitions); this.capabilities = Objects.requireNonNull(capabilities); this.authority = Objects.requireNonNull(authority); this.json = Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key()); var owner = owners.resolve(access, request.key());
        var source = service.export(access.securityContext(), owner, AgentPolicyCodes.RUNTIME, request.localVersionId());
        return artifact(access, owner, request.key(), request.originDomain(), source);
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key()); var owner = owners.resolve(access, reference.key());
        authority.requireAllowed(access.securityContext(), owner, "agent:policy:read");
        var target = sourceTarget(access, owner, reference.key().resourceCode());
        var source = service.exportVersion(access.securityContext(), owner, AgentPolicyCodes.RUNTIME, target, ordinal(reference.version()));
        var result = artifact(access, owner, reference.key(), reference.originDomain(), source); if (!result.ref().equals(reference)) throw invalid(); return result;
    }
    private PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, ArtifactKey key, String origin, AgentPolicyInstallationService.Source source) {
        var portable = AgentPolicyPortableContent.from(source.definition()); var target = targetIdentity(access, owner, source.definition().target());
        if (!target.resourceCode().equals(key.resourceCode())) throw invalid();
        var requirements = new ArrayList<EnvironmentRequirement>();
        if (portable.targetLogicalKey() != null) {
            var contract = json.canonicalJson(Map.of("schemaVersion", 1, "targetKind", source.definition().target().scope().name(),
                    "logicalCode", target.code(), "sourceVersion", target.ordinal()));
            String kind = portable.bindingSlots().get(portable.targetLogicalKey()).name();
            requirements.add(new EnvironmentRequirement(portable.targetLogicalKey(), kind, contract, json.digest(contract)));
        }
        if (key.metadataScope().equals("TENANT")) requirements.add(io.saasforge.metadatarelease.core.InstallationOwnerResolver.tenantRequirement(key));
        var payload = AgentPolicyPortableContent.encode(portable); var version = Integer.toString(source.policy().policyVersion());
        var qualified = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
        var digest = json.artifactDigest(key, origin, version, 1, payload, List.of(), qualified, List.of(), List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(), qualified, List.of(), List.of());
    }
    private record TargetIdentity(String resourceCode, String code, int ordinal) { }
    private TargetIdentity targetIdentity(ReleaseAccess access, NativeMetadataOwner owner, AgentPolicyTarget target) {
        var scope = scope(owner);
        if (target.scope() == AgentPolicyScope.APP || target.scope() == AgentPolicyScope.TENANT) return new TargetIdentity(AgentPolicyCodes.RUNTIME, AgentPolicyCodes.RUNTIME, 0);
        String code; int ordinal; MetadataOwner actual;
        if (target.scope() == AgentPolicyScope.AGENT_RELEASE) {
            var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), target.scopeRefId()).filter(row -> visible(scope, row.scope())).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            var root = definitions.findExactById(release.scope(), release.definitionId()).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            code = root.code(); ordinal = release.releaseNo(); actual = release.scope();
        } else {
            var version = capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), target.scopeRefId()).filter(row -> visible(scope, row.scope())).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            var root = capabilities.findExactById(version.scope(), version.capabilityId()).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            if (!root.code().equals(version.ref().capabilityCode())) throw invalid(); code = root.code(); ordinal = version.ref().capabilityVersion(); actual = version.scope();
        }
        requireTargetRead(access, actual, target.scope());
        String targetScope = actual.tenantId() == null ? "APP" : "TENANT";
        return new TargetIdentity(AgentPolicyCodes.RUNTIME + ":" + target.scope() + ":" + targetScope + ":" + code + ":" + ordinal, code, ordinal);
    }
    private AgentPolicyTarget sourceTarget(ReleaseAccess access, NativeMetadataOwner owner, String code) {
        if (code.equals(AgentPolicyCodes.RUNTIME)) return owner.scope().equals(MetadataScope.APP) ? AgentPolicyTarget.forApp() : AgentPolicyTarget.forTenant();
        var fields = code.split(":", -1);
        if (fields.length != 5 || !fields[0].equals(AgentPolicyCodes.RUNTIME) || !List.of("APP", "TENANT").contains(fields[2])) throw invalid();
        var targetOwner = new NativeMetadataOwner(MetadataScope.valueOf(fields[2]), owner.appId(), fields[2].equals("TENANT") ? owner.tenantId() : null);
        var scope = scope(targetOwner); var type = AgentPolicyScope.valueOf(fields[1]); requireTargetRead(access, scope, type);
        if (type == AgentPolicyScope.AGENT_RELEASE) {
            var root = definitions.findExactByCode(scope, fields[3]).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            var release = releases.findVisibleByDefinitionAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), root.id(), ordinal(fields[4])).filter(row -> row.scope().equals(scope)).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
            return AgentPolicyTarget.forAgentRelease(release.id());
        }
        if (type != AgentPolicyScope.CAPABILITY) throw invalid();
        var version = capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), AgentCapabilityRef.of(fields[3], ordinal(fields[4]))).filter(row -> row.scope().equals(scope)).orElseThrow(AgentPolicyPortableArtifactExporter::invalid);
        return AgentPolicyTarget.forCapability(version.id());
    }
    private void requireTargetRead(ReleaseAccess access, MetadataOwner scope, AgentPolicyScope type) {
        authority.requireAllowed(access.securityContext(), new NativeMetadataOwner(scope.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, scope.appId(), scope.tenantId()),
                type == AgentPolicyScope.AGENT_RELEASE ? "agent:definition:read" : "agent:capability:read");
    }
    private static MetadataOwner scope(NativeMetadataOwner owner) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); }
    private static boolean visible(MetadataOwner owner, MetadataOwner target) { return owner.appId().equals(target.appId()) && (target.tenantId() == null || target.tenantId().equals(owner.tenantId())); }
    private static int ordinal(String version) { if (!version.matches("[1-9][0-9]{0,9}")) throw invalid(); try { return Integer.parseInt(version); } catch (NumberFormatException failure) { throw invalid(); } }
    private static void requireKey(ArtifactKey key) { if (!key.resourceType().equals("AGENT_POLICY") || !List.of("APP", "TENANT").contains(key.metadataScope())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_POLICY_SOURCE_INVALID"); }
}
