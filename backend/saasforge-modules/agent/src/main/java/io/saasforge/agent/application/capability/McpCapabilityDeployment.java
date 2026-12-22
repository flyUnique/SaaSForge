package io.saasforge.agent.application.capability;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas;
import io.saasforge.agent.application.mcp.AgentMcpToolSchemas;
import io.saasforge.agent.core.capability.AgentCapabilityContentHasher;
import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Remote discovery is read-only and outside transactions; formal publication consumes frozen native facts. */
public final class McpCapabilityDeployment implements AgentCapabilityDeploymentPort {
    private final AgentMcpConnectionRepository connections;
    private final AgentMcpClient client;
    private final String deploymentRevision;
    public McpCapabilityDeployment(AgentMcpConnectionRepository connections, AgentMcpClient client, String deploymentRevision) {
        this.connections = Objects.requireNonNull(connections); this.client = Objects.requireNonNull(client);
        if (deploymentRevision == null || !deploymentRevision.matches("[0-9a-f]{64}")) throw changed();
        this.deploymentRevision = deploymentRevision;
    }
    @Override public Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("AGENT_MCP_DEPLOYMENT_PROBE_IN_TRANSACTION");
        var current = current(original, owner, declaration, false);
        if (client.unavailableReason(current.connection()) != null) throw changed();
        var probe = fence.probe(() -> Objects.requireNonNull(client.discover(current.connection(), Duration.ofMillis(declaration.specification().timeoutMillis()), new AgentMcpExecution.Installation(original, fence, current.credentialRevision()))));
        var binding = AgentMcpCapabilitySchemas.binding(declaration.specification());
        if (probe.failureCode() != null || !AgentMcpToolSchemas.toolSchemaDigest(AgentMcpToolSchemas.tool(probe.tools(), binding.toolName())).equals(binding.toolSchemaDigest())) throw changed();
        if (!current.equals(current(original, owner, declaration, false))) throw changed();
        return evidence(owner, declaration, current);
    }
    public Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration) {
        return evidence(owner, declaration, current(original, owner, declaration, TransactionSynchronizationManager.isActualTransactionActive()));
    }
    public void verifyNativeVersion(AgentCapabilityVersion version) {
        if (version.executionTarget() != AgentCapabilityExecutionTarget.MCP || version.kind() != AgentCapabilityKind.TOOL || !(version.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT)) throw changed();
        var spec = AgentCapabilitySpecification.from(version);
        if (!version.contentHash().equals(AgentCapabilityContentHasher.sha256Hex(spec))) throw changed();
        var binding = AgentMcpCapabilitySchemas.binding(spec);
        var snapshot = connections.findDiscoveryById(version.scope(), binding.connectionId(), binding.snapshotId()).filter(row -> row.scope().equals(version.scope())).orElseThrow(McpCapabilityDeployment::changed);
        AgentMcpCapabilitySchemas.verify(spec, snapshot);
    }
    public AgentCapabilityVersion materialize(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            Long parentId, Long versionId, AgentCapabilityRef ref, Instant now, Evidence expected) {
        if (!Objects.requireNonNull(expected).equals(lock(original, owner, declaration)) || !ref.capabilityCode().equals(declaration.code())) throw changed();
        var s = declaration.specification();
        return new AgentCapabilityVersion(versionId, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()), parentId, ref, declaration.kind(), s.executionTarget(),
                AgentCapabilityVersionStatus.STAGED, s.inputSchema(), s.outputSchema(), s.dataClassification(), s.requiredPermissions(), s.allowedPrincipalTypes(),
                s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(), s.retryPolicyPayload(), s.costModelPayload(),
                s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), s.compensationCapabilityVersionId(), AgentCapabilityContentHasher.sha256Hex(s), original.actor().actorId(),
                null, null, null, now, now, 0);
    }
    private Current current(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration, boolean lock) {
        if (original == null || original.sessionId() == null || original.actor() == null || original.actor().actorType() != PrincipalType.SYS_USER
                || !owner.scope().equals(MetadataScope.TENANT) || !Objects.equals(original.appId(), owner.appId()) || declaration.kind() != AgentCapabilityKind.TOOL
                || declaration.specification().executionTarget() != AgentCapabilityExecutionTarget.MCP) throw changed();
        var spec = declaration.specification();
        if (spec.timeoutMillis() > 120000 || spec.maxInputBytes() > 131072 || spec.maxOutputBytes() > 524288) throw changed();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); var binding = AgentMcpCapabilitySchemas.binding(spec);
        var connection = (lock ? connections.lockById(scope, binding.connectionId()) : connections.findById(scope, binding.connectionId()))
                .filter(row -> row.scope().equals(scope) && row.id().equals(binding.connectionId()) && row.status() == AgentMcpConnectionStatus.ACTIVE
                        && row.versionNo() == binding.connectionVersionNo() && row.code().equals(binding.connectionCode())).orElseThrow(McpCapabilityDeployment::changed);
        var snapshot = connections.findLatestDiscovery(scope, connection.id()).filter(row -> row.scope().equals(scope) && row.id().equals(binding.snapshotId())).orElseThrow(McpCapabilityDeployment::changed);
        AgentMcpCapabilitySchemas.verify(spec, snapshot);
        var revision = client.credentialRevision(connection);
        if (!snapshot.credentialRevision().equals(revision)) throw changed();
        return new Current(connection, snapshot, revision);
    }
    private Evidence evidence(NativeMetadataOwner owner, AgentCapabilityDeclaration declaration, Current current) {
        return new Evidence(AgentCanonicalJson.sha256Value(List.of(owner, declaration, AgentCanonicalJson.sha256Value(current.connection()), AgentCanonicalJson.sha256Value(current.snapshot()), current.credentialRevision(), deploymentRevision)));
    }
    private record Current(AgentMcpConnection connection, AgentMcpDiscoverySnapshot snapshot, String credentialRevision) { }
    private static IllegalStateException changed() { return new IllegalStateException("AGENT_MCP_DEPLOYMENT_CHANGED"); }
}
