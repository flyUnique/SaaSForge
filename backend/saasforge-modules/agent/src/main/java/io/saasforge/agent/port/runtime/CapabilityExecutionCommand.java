package io.saasforge.agent.port.runtime;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CapabilityExecutionCommand(
        SecurityContext context,
        AgentCapabilityVersion capabilityVersion,
        Long runId,
        Long stepId,
        Long toolCallId,
        Long agentReleaseId,
        JsonNode proposedArguments,
        String idempotencyKey,
        AgentScopeInvocation invocation,
        CapabilityExecutionAuthority externalAuthority
) {
    public CapabilityExecutionCommand {
        if (invocation != null && externalAuthority != null) throw new IllegalArgumentException("ambiguous execution authority");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(capabilityVersion, "capabilityVersion must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
        proposedArguments = Objects.requireNonNull(
                proposedArguments,
                "proposedArguments must not be null"
        ).deepCopy();
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
    }

    public CapabilityExecutionCommand(SecurityContext context, AgentCapabilityVersion capabilityVersion,
            Long runId, Long stepId, Long toolCallId, Long agentReleaseId, JsonNode proposedArguments, String idempotencyKey) {
        this(context, capabilityVersion, runId, stepId, toolCallId, agentReleaseId, proposedArguments, idempotencyKey, null, null);
    }

    @Override
    public JsonNode proposedArguments() {
        return proposedArguments.deepCopy();
    }

    @Override
    public String toString() {
        return "CapabilityExecutionCommand[runId=" + runId
                + ",stepId=" + stepId
                + ",toolCallId=" + toolCallId
                + ",agentReleaseId=" + agentReleaseId
                + ",capabilityRef=" + capabilityVersion.ref()
                + ",executionTarget=" + capabilityVersion.executionTarget()
                + ",idempotencyKey=" + idempotencyKey + "]";
    }
}
