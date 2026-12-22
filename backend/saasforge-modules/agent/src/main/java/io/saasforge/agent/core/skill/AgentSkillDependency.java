package io.saasforge.agent.core.skill;

import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentSkillDependency(Long skillReleaseId, AgentSkillRef skillRef) {

    public AgentSkillDependency {
        skillReleaseId = AgentContracts.requirePositiveId(skillReleaseId, "skillReleaseId");
        skillRef = Objects.requireNonNull(skillRef, "skillRef must not be null");
    }
}
