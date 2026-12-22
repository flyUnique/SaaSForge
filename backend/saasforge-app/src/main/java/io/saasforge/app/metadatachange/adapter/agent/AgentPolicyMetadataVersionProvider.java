package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import java.util.LinkedHashMap;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;

/** Policy target and owner remain separate. Runtime visibility fallback is never used to read history. */
public final class AgentPolicyMetadataVersionProvider implements MetadataVersionProvider {
    private final AgentPolicyRepository repository;
    private final NativeMetadataVersionSupport support;
    public AgentPolicyMetadataVersionProvider(AgentPolicyRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "AGENT_POLICY_REFERENCE", false, false, "POLICY_REFERENCE_IS_EXPLICIT", null);
    }
    @Override public String resourceType() { return "AGENT_POLICY"; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "agent:policy:read");
        if (!"ADMIN".equals(context.tenantContext().tenantType()) || !context.hasDataScope("agent:policy", DataScopeType.ALL)
                || identity.scope() == MetadataScope.APP && !context.roleCodes().contains(SecurityRoles.SUPER_ADMIN)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "Agent policy governance scope required");
        }
        target(identity);
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var key = target(identity);
        var owner = owner(identity);
        var rows = repository.pageExactHistory(owner, key.target(), key.code(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, key, row)).toList(),
                repository.countExactHistory(owner, key.target(), key.code()));
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var key = target(identity);
        var row = repository.findExactHistory(owner(identity), key.target(), key.code(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!revisionId.equals(row.id())) throw notFound();
        return revision(identity, key, row);
    }
    private MetadataRevision revision(MetadataIdentity identity, Key key, AgentPolicy row) {
        if (!row.scope().equals(owner(identity)) || !row.target().equals(key.target()) || !row.policyCode().equals(key.code())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("targetScope", row.target().scope());
        fields.put("scopeRefId", row.target().scopeRefId());
        fields.put("policyCode", row.policyCode());
        var content = row.content();
        fields.put("executionEnabled", content.executionEnabled());
        fields.put("maxModelTurns", content.maxModelTurns());
        fields.put("maxToolCalls", content.maxToolCalls());
        fields.put("maxWriteActions", content.maxWriteActions());
        fields.put("maxWallClockMillis", content.maxWallClockMillis());
        fields.put("maxInputTokens", content.maxInputTokens());
        fields.put("maxOutputTokens", content.maxOutputTokens());
        fields.put("maxOutputBytes", content.maxOutputBytes());
        fields.put("minimumRiskLevel", content.minimumRiskLevel());
        fields.put("minimumApprovalMode", content.minimumApprovalMode());
        boolean retired = row.status() == AgentPolicyStatus.RETIRED;
        return support.revision(identity, row.id(), row.policyVersion(), retired ? row.retiredBy() : row.activatedBy(),
                retired ? row.retiredAt() : row.activatedAt(), row.status().name(), row.status() == AgentPolicyStatus.ACTIVE,
                row.id() + ":" + row.contentHash(), 1, fields);
    }
    private MetadataOwner owner(MetadataIdentity identity) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(identity.appId(), identity.tenantId()); }
    private record Key(AgentPolicyTarget target, String code) { }
    private Key target(MetadataIdentity identity) {
        try {
            String[] parts = identity.resourceKey().split(":", -1);
            var scope = AgentPolicyScope.valueOf(parts[0]);
            boolean hasReference = scope == AgentPolicyScope.AGENT_RELEASE || scope == AgentPolicyScope.CAPABILITY;
            if (parts.length != (hasReference ? 3 : 2)
                    || scope == AgentPolicyScope.APP && identity.scope() != MetadataScope.APP
                    || scope == AgentPolicyScope.TENANT && identity.scope() != MetadataScope.TENANT) throw notFound();
            String code = parts[parts.length - 1];
            if (!code.matches("[A-Za-z][A-Za-z0-9._-]{0,139}")) throw notFound();
            return new Key(new AgentPolicyTarget(scope, hasReference ? Long.valueOf(parts[1]) : null), code);
        } catch (IllegalArgumentException invalid) { throw notFound(); }
    }
}
