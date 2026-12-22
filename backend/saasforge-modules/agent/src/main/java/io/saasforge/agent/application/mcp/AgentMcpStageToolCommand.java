package io.saasforge.agent.application.mcp;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.support.AgentContracts;
import java.util.Objects;
import java.util.Set;

/** Server derives both schemas and MCP binding; operator must explicitly choose governance. */
public record AgentMcpStageToolCommand(Long connectionId, Long snapshotId, String toolName,
        String capabilityCode, String capabilityName, int capabilityVersion, Set<String> requiredPermissions,
        AgentCapabilityRiskLevel riskLevel, AgentApprovalMode minimumApprovalMode,
        AgentCapabilityIdempotencyMode idempotencyMode, AgentDataClassification dataClassification,
        long timeoutMillis, long maxInputBytes, long maxOutputBytes) {
    public AgentMcpStageToolCommand {
        AgentContracts.requirePositiveId(connectionId, "connectionId");
        AgentContracts.requirePositiveId(snapshotId, "snapshotId");
        toolName = AgentContracts.requireNonBlank(toolName, "toolName");
        capabilityCode = AgentContracts.requireNonBlank(capabilityCode, "capabilityCode");
        capabilityName = AgentContracts.requireNonBlank(capabilityName, "capabilityName");
        if (!capabilityCode.matches("[A-Za-z][A-Za-z0-9._-]{0,139}") || capabilityName.length() > 200) {
            throw new IllegalArgumentException("Invalid capability identity");
        }
        AgentContracts.requirePositive(capabilityVersion, "capabilityVersion");
        requiredPermissions = AgentContracts.copySortedNonBlankStrings(requiredPermissions, "requiredPermissions");
        if (requiredPermissions.isEmpty()) {
            throw new IllegalArgumentException("MCP publication requires explicit permissions");
        }
        Objects.requireNonNull(riskLevel, "riskLevel required");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode required");
        Objects.requireNonNull(idempotencyMode, "idempotencyMode required");
        Objects.requireNonNull(dataClassification, "dataClassification required");
        AgentContracts.requirePositive(timeoutMillis, "timeoutMillis");
        AgentContracts.requirePositive(maxInputBytes, "maxInputBytes");
        AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        if (timeoutMillis > 120_000 || maxInputBytes > 131_072 || maxOutputBytes > 524_288) {
            throw new IllegalArgumentException("MCP publication limits exceed client bounds");
        }
    }
}
