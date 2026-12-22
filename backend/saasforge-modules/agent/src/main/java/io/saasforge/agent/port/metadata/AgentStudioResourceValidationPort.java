package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.security.SecurityContext;

public interface AgentStudioResourceValidationPort {

    Long resolveAvatarFileId(SecurityContext context, Long definitionId, String fileCode);

    default void validateForMaterialization(
            SecurityContext context,
            Long definitionId,
            AgentDraftContent content
    ) {
    }

    static AgentStudioResourceValidationPort unavailable() {
        return (context, definitionId, fileCode) -> {
            throw new IllegalStateException("AGENT_STUDIO_FILE_SERVICE_UNAVAILABLE");
        };
    }
}
