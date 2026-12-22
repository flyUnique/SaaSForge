package io.saasforge.agent.port.metadata;

import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.SecurityContext;

import java.util.Set;

/** Native runtime capability validation; independent of the shared AI planner protocol. */
@FunctionalInterface
public interface AgentModelProfileCompatibilityPort {
    default void requireCompatible(
            SecurityContext context,
            io.saasforge.agent.core.definition.AgentReleaseContent content) {
        var required =
                java.util.EnumSet.of(
                        AiProviderCapability.MULTI_MESSAGE,
                        AiProviderCapability.NATIVE_TOOL_CALLING,
                        AiProviderCapability.STRUCTURED_OUTPUT);
        for (String capability : content.requiredProviderCapabilities())
            required.add(AiProviderCapability.valueOf(capability));
        requireCompatible(context, content.modelProfileCode(), Set.copyOf(required));
    }

    void requireCompatible(
            SecurityContext context,
            String modelProfileCode,
            Set<AiProviderCapability> requiredCapabilities);
}
