package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class AgentSkillReleaseMetadataVersionProvider implements MetadataVersionProvider {
    private final AgentSkillReleaseRepository versions;
    private final AgentSkillDefinitionRepository parents;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public AgentSkillReleaseMetadataVersionProvider(AgentSkillReleaseRepository versions, AgentSkillDefinitionRepository parents, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.parents = parents;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "AGENT_SKILL_RELEASE_EXPLICIT", false, false, "SKILL_REFERENCE_IS_EXPLICIT", null);
    }
    @Override public String resourceType() { return "AGENT_SKILL_RELEASE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "agent:skill:read");
        if (!"ADMIN".equals(context.tenantContext().tenantType())
                || !context.hasDataScope("agent:skill", io.saasforge.security.DataScopeType.ALL)) {
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.FORBIDDEN,
                    "METADATA_ACCESS_DENIED", "Agent administration scope required");
        }
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = versions.findExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId()), parent.id(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = versions.pageExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId()), parent.id(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), versions.countExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId()), parent.id()));
    }
    private AgentSkillDefinition parent(MetadataIdentity identity) {
        var parent = parents.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!parent.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, AgentSkillDefinition parent, AgentSkillRelease row) {
        var version = row;
        if (!version.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !parent.id().equals(version.definitionId())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("bodyBytes", version.content().body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        fields.put("bodyDigest", NativeMetadataProviderSupport.rawContentDigest(version.content().body()));
        fields.put("resourceRefsDigest", io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(version.content().resourceRefs()));
        fields.put("applicabilityDigest", io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(version.content().applicability()));
        fields.put("skillDependencies", version.skillDependencies());
        fields.put("capabilityDependencies", version.capabilityDependencies());
        return support.revision(identity, version.id(), version.releaseNo(),
                version.retiredAt() != null ? (version.retiredByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.retiredById() : null)
                        : version.publishedAt() != null ? (version.publishedByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.publishedById() : null)
                        : (version.createdByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.createdById() : null),
                version.retiredAt() != null ? version.retiredAt() : version.publishedAt() != null ? version.publishedAt() : version.createdAt(), version.status().name(), null,
                version.id() + ":" + version.contentHash(), 1, fields);
    }
}
