package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentDefinition;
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

public final class AgentReleaseMetadataVersionProvider implements MetadataVersionProvider {
    private final AgentReleaseRepository versions;
    private final AgentDefinitionRepository parents;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public AgentReleaseMetadataVersionProvider(AgentReleaseRepository versions, AgentDefinitionRepository parents, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.parents = parents;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_CHANNEL, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "AGENT_DEFINITION_CHANNEL", false, false, "AGENT_CHANNEL_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "AGENT_RELEASE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "agent:definition:read");
        if (!"ADMIN".equals(context.tenantContext().tenantType())
                || !context.hasDataScope("agent:definition", io.saasforge.security.DataScopeType.ALL)) {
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
    private AgentDefinition parent(MetadataIdentity identity) {
        var parent = parents.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!parent.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !resourceId(identity).equals(parent.id())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, AgentDefinition parent, AgentRelease row) {
        var version = row;
        if (!version.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !parent.id().equals(version.definitionId())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("modelProfileCode", version.content().modelProfileCode());
        fields.put("requiredProviderCapabilities", version.content().requiredProviderCapabilities());
        fields.put("inputMessageClassification", version.content().inputMessageClassification());
        fields.put("outputMessageClassification", version.content().outputMessageClassification());
        fields.put("audiences", version.content().audiences());
        fields.put("allowedPrincipalTypes", version.content().allowedPrincipalTypes());
        fields.put("allowedAuthenticationMethods", version.content().allowedAuthenticationMethods());
        fields.put("maxModelTurns", version.content().maxModelTurns());
        fields.put("maxToolCalls", version.content().maxToolCalls());
        fields.put("maxWriteActions", version.content().maxWriteActions());
        fields.put("maxWallClockMillis", version.content().maxWallClockMillis());
        fields.put("maxInputTokens", version.content().maxInputTokens());
        fields.put("maxOutputTokens", version.content().maxOutputTokens());
        fields.put("maxOutputBytes", version.content().maxOutputBytes());
        fields.put("minimumRiskLevel", version.content().minimumRiskLevel());
        fields.put("minimumApprovalMode", version.content().minimumApprovalMode());
        fields.put("retentionPolicy", java.util.Map.of("messageContent", version.content().retentionPolicy().messageContent().toString(),
                "toolArguments", version.content().retentionPolicy().toolArguments().toString(), "toolResult", version.content().retentionPolicy().toolResult().toString(),
                "approvalFrozenArguments", version.content().retentionPolicy().approvalFrozenArguments().toString()));
        fields.put("timingPolicy", java.util.Map.of("approvalTtl", version.content().timingPolicy().approvalTtl().toString()));
        fields.put("systemInstructionBytes", version.content().systemInstruction().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        fields.put("systemInstructionDigest", NativeMetadataProviderSupport.rawContentDigest(version.content().systemInstruction()));
        fields.put("outputSchemaDigest", io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(version.content().outputSchema()));
        fields.put("capabilityBindings", version.capabilityBindings());
        fields.put("skillBindings", version.skillBindings());
        return support.revision(identity, version.id(), version.releaseNo(),
                version.abandonedAt() != null ? (version.abandonedByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.abandonedById() : null)
                        : version.retiredAt() != null ? version.retiredBy() : version.publishedAt() != null ? version.publishedBy() : version.createdBy(),
                version.abandonedAt() != null ? version.abandonedAt() : version.retiredAt() != null ? version.retiredAt()
                        : version.publishedAt() != null ? version.publishedAt() : version.createdAt(), version.status().name(), null,
                version.id() + ":" + version.contentHash(), 1, fields);
    }
}
