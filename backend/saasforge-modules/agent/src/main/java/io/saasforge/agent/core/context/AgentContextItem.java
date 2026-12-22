package io.saasforge.agent.core.context;

import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;

import java.util.Objects;

public record AgentContextItem(
        String itemKey,
        AgentContextSource source,
        AgentContextTrustLevel trustLevel,
        AgentDataClassification dataClassification,
        AgentContextReduction reduction,
        AgentContextRole role,
        String content,
        String digest,
        AgentCapabilityRef requiredCapabilityRef,
        Long toolCallId,
        String toolName,
        long orderKey
) {
    public AgentContextItem {
        itemKey = AgentContracts.requireNonBlank(itemKey, "itemKey");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(trustLevel, "trustLevel must not be null");
        Objects.requireNonNull(dataClassification, "dataClassification must not be null");
        Objects.requireNonNull(reduction, "reduction must not be null");
        Objects.requireNonNull(role, "role must not be null");
        content = AgentContracts.requireNonBlank(content, "content");
        digest = AgentContracts.requireLowercaseHex64(digest, "digest");
        toolCallId = toolCallId == null ? null : AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        toolName = toolName == null ? null : AgentContracts.requireNonBlank(toolName, "toolName");
        AgentContracts.requireNonNegative(orderKey, "orderKey");
        validateToolMetadata(role, toolCallId, toolName);
    }

    @Override
    public String toString() {
        return "AgentContextItem[itemKey=" + itemKey + ",source=" + source
                + ",digest=" + digest + "]";
    }

    private static void validateToolMetadata(AgentContextRole role, Long toolCallId, String toolName) {
        if (role == AgentContextRole.TOOL) {
            if (toolCallId == null) {
                throw new IllegalArgumentException("toolCallId must not be null for TOOL context");
            }
            if (toolName == null) {
                throw new IllegalArgumentException("toolName must not be blank for TOOL context");
            }
            return;
        }
        if (toolCallId != null || toolName != null) {
            throw new IllegalArgumentException("tool metadata is only allowed for TOOL context");
        }
    }
}
