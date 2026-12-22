package io.saasforge.agent.port.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record CapabilityDispatchCommand(
        SecurityContext context,
        Long runId,
        Long asyncJobId,
        Long stepId,
        Long toolCallId,
        Long agentReleaseId,
        String capabilityCode,
        int capabilityVersion,
        JsonNode proposedArguments,
        Instant approvalExpiresAt,
        String idempotencyKey,
        AgentExecutionPurpose executionPurpose
) {
    public CapabilityDispatchCommand(
            SecurityContext context,
            Long runId,
            Long asyncJobId,
            Long stepId,
            Long toolCallId,
            Long agentReleaseId,
            String capabilityCode,
            int capabilityVersion,
            JsonNode proposedArguments,
            Instant approvalExpiresAt,
            String idempotencyKey
    ) {
        this(
                context, runId, asyncJobId, stepId, toolCallId, agentReleaseId, capabilityCode,
                capabilityVersion, proposedArguments, approvalExpiresAt, idempotencyKey,
                AgentExecutionPurpose.PRODUCTION
        );
    }

    public CapabilityDispatchCommand {
        Objects.requireNonNull(context, "context must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
        capabilityCode = AgentContracts.requireNonBlank(capabilityCode, "capabilityCode");
        capabilityVersion = AgentContracts.requirePositive(capabilityVersion, "capabilityVersion");
        proposedArguments = Objects.requireNonNull(proposedArguments, "proposedArguments must not be null").deepCopy();
        approvalExpiresAt = AgentContracts.requireInstant(approvalExpiresAt, "approvalExpiresAt");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(executionPurpose, "executionPurpose must not be null");
    }

    @Override
    public JsonNode proposedArguments() {
        return proposedArguments.deepCopy();
    }

    @Override
    public String toString() {
        return "CapabilityDispatchCommand[runId=" + runId
                + ",asyncJobId=" + asyncJobId
                + ",stepId=" + stepId
                + ",toolCallId=" + toolCallId
                + ",agentReleaseId=" + agentReleaseId
                + ",capabilityCode=" + capabilityCode
                + ",capabilityVersion=" + capabilityVersion
                + ",idempotencyKey=" + idempotencyKey + "]";
    }
}
