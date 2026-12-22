package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapability;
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

public final class AgentCapabilityMetadataVersionProvider implements MetadataVersionProvider {
    private final AgentCapabilityRepository versions;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public AgentCapabilityMetadataVersionProvider(AgentCapabilityRepository versions, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "AGENT_CAPABILITY_CATALOG", false, false, "CAPABILITY_CATALOG_IS_NOT_EXECUTABLE", null);
    }
    @Override public String resourceType() { return "AGENT_CAPABILITY"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "agent:capability:read");
        if (!"ADMIN".equals(context.tenantContext().tenantType())
                || !context.hasDataScope("agent:capability", io.saasforge.security.DataScopeType.ALL)) {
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
    private AgentCapability parent(MetadataIdentity identity) {
        var parent = versions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!parent.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !identity.resourceKey().equals(parent.code())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, AgentCapability parent, AgentCapabilityVersion row) {
        var version = row;
        if (!version.scope().equals(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId())) || !parent.id().equals(version.capabilityId())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("kind", version.kind());
        fields.put("executionTarget", version.executionTarget());
        fields.put("inputSchema", version.inputSchema());
        fields.put("outputSchema", version.outputSchema());
        fields.put("dataClassification", version.dataClassification());
        fields.put("requiredPermissions", version.requiredPermissions());
        fields.put("allowedPrincipalTypes", version.allowedPrincipalTypes());
        fields.put("allowedAuthenticationMethods", version.allowedAuthenticationMethods());
        fields.put("audiences", version.audiences());
        fields.put("riskLevel", version.riskLevel());
        fields.put("minimumApprovalMode", version.minimumApprovalMode());
        fields.put("idempotencyMode", version.idempotencyMode());
        fields.put("retryPolicyPayload", version.retryPolicyPayload());
        fields.put("costModelPayload", version.costModelPayload());
        fields.put("timeoutMillis", version.timeoutMillis());
        fields.put("maxInputBytes", version.maxInputBytes());
        fields.put("maxOutputBytes", version.maxOutputBytes());
        fields.put("compensationCapabilityVersionId", version.compensationCapabilityVersionId());
        return support.revision(identity, version.id(), version.ref().capabilityVersion(), null, version.updatedAt(), version.status().name(), null,
                version.id() + ":" + version.contentHash(), 1, fields);
    }
}
