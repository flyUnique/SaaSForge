package io.saasforge.agent.core.payload;


import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.metadata.MetadataOwner;

public final class AgentPayloadContexts {

    private AgentPayloadContexts() {
    }

    public static AgentPayloadContext messageContent(AgentRuntimeScope scope, Long messageId) {
        return new AgentPayloadContext(scope, "MESSAGE", messageId, "CONTENT");
    }

    public static AgentPayloadContext toolArguments(AgentRuntimeScope scope, Long toolCallId) {
        return new AgentPayloadContext(scope, "TOOL_CALL", toolCallId, "ARGUMENTS");
    }

    public static AgentPayloadContext toolResult(AgentRuntimeScope scope, Long toolCallId) {
        return new AgentPayloadContext(scope, "TOOL_CALL", toolCallId, "RESULT");
    }

    public static AgentPayloadContext approvalFrozenArguments(AgentRuntimeScope scope, Long approvalId) {
        return new AgentPayloadContext(scope, "APPROVAL", approvalId, "FROZEN_ARGUMENTS");
    }

    public static AgentPayloadContext draftContent(MetadataOwner scope, Long draftId) {
        MetadataOwner requiredScope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        String aggregateType = (requiredScope.scope() == io.saasforge.metadata.MetadataScope.APP)
                ? "AGENT_DRAFT_APP_SHARED"
                : "AGENT_DRAFT_TENANT";
        return new AgentPayloadContext(
                requiredScope.appId(),
                requiredScope.tenantId(),
                aggregateType,
                draftId,
                "CONTENT"
        );
    }

    public static AgentPayloadContext scheduleInput(AgentRuntimeScope scope, Long bindingId) {
        return new AgentPayloadContext(scope, "AGENT_SCHEDULE_BINDING", bindingId, "SCHEDULE_INPUT");
    }
}
