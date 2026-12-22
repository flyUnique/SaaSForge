package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentReleaseSkillBinding(
        Long skillReleaseId,
        AgentSkillRef skillRef,
        String contentHash
) {

    public AgentReleaseSkillBinding {
        skillReleaseId = AgentContracts.requirePositiveId(skillReleaseId, "skillReleaseId");
        skillRef = Objects.requireNonNull(skillRef, "skillRef must not be null");
        contentHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
    }
}
