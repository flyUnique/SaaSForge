package io.saasforge.app.metadatarelease.adapter.binding;


import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class McpBindingResolver implements EnvironmentBindingResolver {
    private final BindingValue.Kind kind;
    private final AgentMcpMemberSchemas.MemberType memberType;
    private final AgentMcpConnectionRepository connections;
    private final AgentMcpBindingCandidateRepository candidates;
    private final AgentMcpClient client;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public McpBindingResolver(BindingValue.Kind kind, AgentMcpConnectionRepository connections,
            AgentMcpBindingCandidateRepository candidates, AgentMcpClient client) {
        this.kind = Objects.requireNonNull(kind);
        this.memberType = switch (kind) {
            case MCP_TOOL -> AgentMcpMemberSchemas.MemberType.TOOL; case MCP_RESOURCE -> AgentMcpMemberSchemas.MemberType.RESOURCE;
            case MCP_RESOURCE_TEMPLATE -> AgentMcpMemberSchemas.MemberType.RESOURCE_TEMPLATE; case MCP_PROMPT -> AgentMcpMemberSchemas.MemberType.PROMPT;
            default -> throw new IllegalArgumentException("invalid MCP binding kind");
        };
        this.connections = Objects.requireNonNull(connections); this.candidates = Objects.requireNonNull(candidates);
        this.client = Objects.requireNonNull(client);
    }
    @Override public Set<String> requiredPermissions() { return Set.of("agent:mcp:read"); }
    @Override public BindingValue.Kind kind() { return kind; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requireAccess(access);
        if (scope.resourceTenantId() == null) throw unavailable();
        var nativeScope = MetadataOwner.tenant(access.appId(), scope.resourceTenantId());
        var nativePage = candidates.page(nativeScope, memberType, query.offset(), query.limit(), query.search());
        String digest = requiredDigest(requirement);
        List<BindingCandidate> available = new ArrayList<>();
        for (var candidate : nativePage) {
            try {
                var resolved = resolve(scope, requirement, new BindingValue.McpMember(candidate.connectionId(), candidate.snapshotId().toString(),
                        BindingValue.McpMemberType.valueOf(memberType.name()), candidate.memberCode(), digest));
                available.add(new BindingCandidate(resolved.value(), label(candidate.memberCode()), resolved.targetConfigRevision()));
            } catch (IllegalArgumentException exception) {
                // Stale discovery or an incompatible schema does not stop later native pages.
            }
        }
        return new BindingCandidatePage(available, nativePage.size() == query.limit() ? Math.addExact(query.offset(), nativePage.size()) : null);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requireAccess(access);
        if (!(value instanceof BindingValue.McpMember reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (scope.resourceTenantId() == null) throw unavailable();
        var nativeScope = MetadataOwner.tenant(access.appId(), scope.resourceTenantId());
        var connection = connections.findById(nativeScope, reference.connectionId()).filter(c -> c.scope().equals(nativeScope)
                && c.id().equals(reference.connectionId()) && c.status() == AgentMcpConnectionStatus.ACTIVE).orElseThrow(McpBindingResolver::unavailable);
        var snapshot = connections.findLatestDiscovery(nativeScope, connection.id()).filter(s -> s.scope().equals(nativeScope)
                && s.connectionId().equals(connection.id()) && s.id().toString().equals(reference.discoveryRevision())
                && s.discoveryStatus() == AgentMcpDiscoveryStatus.SUCCEEDED && s.connectionVersionNo() == connection.versionNo())
                .orElseThrow(McpBindingResolver::unavailable);
        if (client.unavailableReason(connection) != null
                || !client.credentialsMatch(connection, snapshot.credentialRevision())) throw unavailable();
        String memberDigest = AgentMcpMemberSchemas.schemaDigest(AgentMcpMemberSchemas.require(snapshot, memberType, reference.memberCode()), memberType);
        if (!memberDigest.equals(reference.schemaDigest()) || !memberDigest.equals(requiredDigest(requirement)))
            throw new IllegalArgumentException("RELEASE_TARGET_MCP_SCHEMA_MISMATCH");
        String revision = connection.versionNo() + ":" + snapshot.id() + ":" + snapshot.schemaDigest();
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("appId", access.appId().toString(),
                "tenantId", scope.resourceTenantId().toString(), "connectionId", connection.id().toString(),
                "revision", revision, "memberCode", reference.memberCode(), "schema", memberDigest)));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_MCP_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_MCP_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_MCP_UNAVAILABLE"));
        }
    }
    private static String requiredDigest(EnvironmentRequirement requirement) {
        return BindingContracts.digest(BindingContracts.read(requirement, Set.of("schemaVersion", "memberSchemaDigest")), "memberSchemaDigest");
    }
    private static void requireAccess(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("agent:mcp:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_MCP_DENIED");
    }
    private static String label(String code) { return code.length() <= 256 ? code : code.substring(0, 253) + "..."; }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("RELEASE_TARGET_MCP_UNAVAILABLE"); }
}
