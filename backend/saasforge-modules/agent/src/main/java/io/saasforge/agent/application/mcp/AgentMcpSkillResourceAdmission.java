package io.saasforge.agent.application.mcp;

import java.util.Set;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Remote discovery happens only during preparation; finalization checks typed, locked native facts. */
public final class AgentMcpSkillResourceAdmission implements AgentSkillResourcePort {
    private final AgentMcpConnectionRepository connections;
    private final java.util.Optional<AgentMcpClient> client;
    private final MetadataOwnerAuthorizationPort authority;
    private final String deploymentManifestDigest;

    public AgentMcpSkillResourceAdmission(AgentMcpConnectionRepository connections, java.util.Optional<AgentMcpClient> client,
            MetadataOwnerAuthorizationPort authority, String deploymentManifestDigest) {
        this.connections = Objects.requireNonNull(connections);
        this.client = Objects.requireNonNull(client);
        this.authority = Objects.requireNonNull(authority);
        if (deploymentManifestDigest == null || !deploymentManifestDigest.matches("[0-9a-f]{64}")) throw changed();
        this.deploymentManifestDigest = deploymentManifestDigest;
    }

    @Override public Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentSkillContent content,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("AGENT_SKILL_RESOURCE_PROBE_IN_TRANSACTION");
        var before = current(original, owner, content, false);
        var references = AgentSkillExternalReference.parse(content.resourceRefs());
        for (var entry : before.members().entrySet()) {
            var connection = entry.getValue().connection();
            var availableClient = client.orElseThrow(AgentMcpSkillResourceAdmission::clientUnavailable);
            if (availableClient.unavailableReason(connection) != null) throw changed();
            var remote = fence.probe(() -> Objects.requireNonNull(availableClient.discover(connection, Duration.ofSeconds(30), new AgentMcpExecution.Installation(original, fence, entry.getValue().credentialRevision()))));
            if (remote.failureCode() != null) throw changed();
            // Apply the native discovery bounds before matching members from a remote response.
            AgentMcpDiscoverySnapshot.schemaDigest(remote.tools(), remote.resources(), remote.prompts(), remote.resourceTemplates());
            for (var reference : references.stream().filter(value -> value.connectionCode().equals(entry.getKey())).toList()) {
                var type = type(reference);
                var local = member(entry.getValue().snapshot(), reference);
                var actual = remote(remote, reference);
                AgentMcpMemberSchemas.validateArguments(actual, type, reference.arguments());
                if (!AgentMcpMemberSchemas.schemaDigest(local, type).equals(AgentMcpMemberSchemas.schemaDigest(actual, type))) throw changed();
            }
        }
        var proof = evidence(owner, content, before);
        if (!proof.equals(evidence(owner, content, current(original, owner, content, false)))) throw changed();
        return proof;
    }

    @Override public Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentSkillContent content) {
        return evidence(owner, content, current(original, owner, content, TransactionSynchronizationManager.isActualTransactionActive()));
    }

    private Current current(SecurityContext original, NativeMetadataOwner owner, AgentSkillContent content, boolean lock) {
        if (original == null || original.sessionId() == null || original.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(original.appId(), owner.appId()) || !Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())) throw changed();
        var references = AgentSkillExternalReference.parse(content.resourceRefs());
        if (references.isEmpty()) return new Current(Map.of());
        if (client.isEmpty()) throw clientUnavailable();
        if (!owner.scope().equals(MetadataScope.TENANT) || !authority.requireAllowed(original, owner, "agent:mcp:read").owner().equals(owner)) throw changed();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        var selected = new ArrayList<AgentMcpConnection>();
        for (String code : references.stream().map(AgentSkillExternalReference::connectionCode).distinct().sorted().toList()) {
            selected.add(connections.findByCode(scope, code).filter(row -> row.scope().equals(scope) && row.code().equals(code)).orElseThrow(AgentMcpSkillResourceAdmission::changed));
        }
        var members = new LinkedHashMap<String, Member>();
        for (var selectedRow : selected.stream().sorted(Comparator.comparing(AgentMcpConnection::id)).toList()) {
            var row = lock ? connections.lockById(scope, selectedRow.id()).orElseThrow(AgentMcpSkillResourceAdmission::changed) : selectedRow;
            if (!row.equals(selectedRow) || row.status() != AgentMcpConnectionStatus.ACTIVE) throw changed();
            var snapshot = connections.findLatestDiscovery(scope, row.id()).filter(value -> value.scope().equals(scope)
                    && value.connectionId().equals(row.id()) && value.discoveryStatus() == AgentMcpDiscoveryStatus.SUCCEEDED
                    && value.connectionVersionNo() == row.versionNo()).orElseThrow(AgentMcpSkillResourceAdmission::changed);
            for (var reference : references.stream().filter(value -> value.connectionCode().equals(row.code())).toList()) {
                AgentMcpMemberSchemas.validateArguments(member(snapshot, reference), type(reference), reference.arguments());
            }
            var revision = client.orElseThrow().credentialRevision(row);
            if (!snapshot.credentialRevision().equals(revision)) throw changed();
            members.put(row.code(), new Member(row, snapshot, revision));
        }
        return new Current(Map.copyOf(members));
    }

    private Evidence evidence(NativeMetadataOwner owner, AgentSkillContent content, Current current) {
        var rows = new LinkedHashMap<String, ResourceFact>();
        current.members().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> rows.put(entry.getKey(),
                new ResourceFact(AgentCanonicalJson.sha256Value(entry.getValue().connection()), AgentCanonicalJson.sha256Value(entry.getValue().snapshot()), entry.getValue().credentialRevision())));
        return new Evidence(AgentCanonicalJson.sha256Value(new Facts(owner, content, Map.copyOf(rows), deploymentManifestDigest)));
    }
    private static IllegalStateException clientUnavailable() {
        return new IllegalStateException("AGENT_SKILL_MCP_CLIENT_UNAVAILABLE");
    }
    private static JsonNode member(AgentMcpDiscoverySnapshot snapshot, AgentSkillExternalReference reference) {
        return AgentMcpMemberSchemas.require(snapshot, type(reference), reference.target());
    }
    private static JsonNode remote(AgentMcpDiscoveryResult discovery, AgentSkillExternalReference reference) {
        JsonNode members = switch (reference.type()) {
            case MCP_RESOURCE -> discovery.resources();
            case MCP_RESOURCE_TEMPLATE -> discovery.resourceTemplates();
            case MCP_PROMPT -> discovery.prompts();
        };
        String field = switch (reference.type()) {
            case MCP_RESOURCE -> "uri";
            case MCP_RESOURCE_TEMPLATE -> "uriTemplate";
            case MCP_PROMPT -> "name";
        };
        var matches = new ArrayList<JsonNode>();
        members.forEach(row -> { if (reference.target().equals(row.path(field).asText())) matches.add(row); });
        if (matches.size() != 1) throw changed();
        return matches.getFirst();
    }
    private static AgentMcpMemberSchemas.MemberType type(AgentSkillExternalReference reference) {
        return switch (reference.type()) {
            case MCP_RESOURCE -> AgentMcpMemberSchemas.MemberType.RESOURCE;
            case MCP_RESOURCE_TEMPLATE -> AgentMcpMemberSchemas.MemberType.RESOURCE_TEMPLATE;
            case MCP_PROMPT -> AgentMcpMemberSchemas.MemberType.PROMPT;
        };
    }
    private record Member(AgentMcpConnection connection, AgentMcpDiscoverySnapshot snapshot, String credentialRevision) { }
    private record Current(Map<String, Member> members) { }
    private record ResourceFact(String connectionDigest, String snapshotDigest, String credentialRevision) { }
    private record Facts(NativeMetadataOwner owner, AgentSkillContent content, Map<String, ResourceFact> members, String deploymentManifestDigest) { }
    private static IllegalStateException changed() { return new IllegalStateException("AGENT_SKILL_RESOURCE_CHANGED"); }
}
